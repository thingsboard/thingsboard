// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import {
  afterNextRender,
  Component,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  OnDestroy,
  OnInit,
  ViewChild,
  ViewEncapsulation
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { filter, switchMap, tap } from 'rxjs/operators';
import { AiAssistantPanelService } from '@core/services/ai-assistant-panel.service';
import { PageComponent } from '@shared/components/page.component';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { ActivatedRoute, Router } from '@angular/router';
import { MatDialog } from '@angular/material/dialog';
import {
  afterLoadCustomMenuConfig,
  beforeSaveCustomMenuConfig,
  CustomMenuConfig,
  CustomMenuInfo,
  CustomMenuItem,
  defaultCustomMenuConfig,
  hasInvalidMenuItem,
  isDefaultMenuConfig,
  isDefaultMenuItem,
  MenuItem
} from '@shared/models/custom-menu.models';
import { AbstractControl, FormControl, UntypedFormArray, UntypedFormBuilder, UntypedFormGroup } from '@angular/forms';
import { CustomMenuService } from '@core/http/custom-menu.service';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { Operation, Resource } from '@shared/models/security.models';
import { HasDirtyFlag } from '@core/guards/confirm-on-exit.guard';
import { deepClone, isDefined } from '@core/utils';
import {
  AddCustomMenuItemDialogComponent,
  AddCustomMenuItemDialogData
} from '@home/pages/custom-menu/add-custom-menu-item.dialog.component';
import { BreakpointObserver } from '@angular/cdk/layout';
import { MediaBreakpoints } from '@shared/models/constants';
import { Subject, Subscription } from 'rxjs';
import { CustomMenuEditorService } from '@home/pages/custom-menu/custom-menu-editor.service';
import { ActionNotificationShow } from '@core/notification/notification.actions';
import { TranslateService } from '@ngx-translate/core';

@Component({
    selector: 'tb-custom-menu-config',
    templateUrl: './custom-menu-config.component.html',
    styleUrls: ['./custom-menu-config.component.scss'],
    encapsulation: ViewEncapsulation.None,
    providers: [CustomMenuEditorService],
    standalone: false
})
export class CustomMenuConfigComponent extends PageComponent implements OnInit, OnDestroy, HasDirtyFlag {

  @ViewChild('menuItemsContainer')
  menuItemsContainer: ElementRef<HTMLElement>;

  private forcePristine = false;

  private observeBreakpointSubscription: Subscription;

  private hideItemsSubject = new Subject<void>();

  get isDirty(): boolean {
    return this.customMenuFormGroup.dirty && !this.forcePristine;
  }

  set isDirty(value: boolean) {
    this.forcePristine = !value;
  }

  hideItems$ = this.hideItemsSubject.asObservable();

  maxIconNameBlockWidth = 256;

  customMenu: CustomMenuInfo;
  customMenuConfig: CustomMenuConfig;

  readonly: boolean;

  showHiddenItems: FormControl = new FormControl<boolean>(true);

  customMenuFormGroup: UntypedFormGroup;

  get hasNotRenderedErrors(): boolean {
    return this.editor.hasNotRenderedErrors(this.editor.rootContainer());
  }

  get dragEnabled(): boolean {
    return !this.readonly && this.visibleMenuItemsControls().length > 1;
  }

  private aiAssistantPanelService = inject(AiAssistantPanelService);
  private destroyRef = inject(DestroyRef);
  readonly editor = inject(CustomMenuEditorService);
  private injector = inject(Injector);
  private translate = inject(TranslateService);

  constructor(protected store: Store<AppState>,
              private fb: UntypedFormBuilder,
              private router: Router,
              private route: ActivatedRoute,
              private customMenuService: CustomMenuService,
              private userPermissionsService: UserPermissionsService,
              private dialog: MatDialog,
              private breakpointObserver: BreakpointObserver) {
    super(store);
    this.customMenu = this.route.snapshot.data.customMenu;
    this.customMenuConfig = this.route.snapshot.data.customMenuConfig;
  }

  ngOnInit(): void {
    this.customMenuFormGroup = this.fb.group({
      items: this.prepareMenuItemsFormArray(this.customMenuConfig.items)
    });
    this.initEditor();
    this.readonly = !this.userPermissionsService.hasGenericPermission(Resource.WHITE_LABELING, Operation.WRITE);
    if (this.readonly) {
      this.customMenuFormGroup.disable({emitEvent: false});
    }
    this.observeBreakpointSubscription =
      this.breakpointObserver.observe([MediaBreakpoints.xs, MediaBreakpoints['gt-xs'], MediaBreakpoints['gt-sm']]).subscribe(() => {
         this.computeMaxIconNameBlockWidth();
    });
    this.computeMaxIconNameBlockWidth();
    this.aiAssistantPanelService.customizationReload$('MENU').pipe(
      filter(event => event.menuId === this.customMenu.id.id),
      tap(event => {
        if (event.deleted) {
          this.forcePristine = true;
          this.goBack();
        }
      }),
      filter(event => !event.deleted && !this.isDirty),
      switchMap(() => this.customMenuService.getCustomMenuConfig(this.customMenu.id.id)),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(config => {
      this.customMenuConfig = afterLoadCustomMenuConfig(config, this.customMenu.scope);
      this.cancel();
    });
  }

  ngOnDestroy() {
    this.observeBreakpointSubscription.unsubscribe();
    super.ngOnDestroy();
  }

  goBack() {
    this.router.navigate(['..'], { relativeTo: this.route });
  }

  cancel() {
    this.customMenuFormGroup.setControl('items', this.prepareMenuItemsFormArray(this.customMenuConfig.items), {emitEvent: false});
    this.initEditor();
    this.customMenuFormGroup.markAsPristine();
  }

  resetToDefault() {
    if (!isDefaultMenuConfig(this.customMenuFormGroup.value, this.customMenu.scope)) {
      const config = defaultCustomMenuConfig(this.customMenu.scope);
      this.customMenuFormGroup.setControl('items', this.prepareMenuItemsFormArray(config.items), {emitEvent: false});
      this.initEditor();
      this.customMenuFormGroup.markAsDirty();
    }
  }

  hideAll() {
    this.editor.hideNotRendered(this.editor.rootContainer());
    this.hideItemsSubject.next();
    if (this.showHiddenItems.value) {
      this.showHiddenItems.setValue(false);
    }
  }

  save() {
    const config: CustomMenuConfig = beforeSaveCustomMenuConfig(this.customMenuFormGroup.value, this.customMenu.scope);
    this.customMenuService.updateCustomMenuConfig(this.customMenu.id.id, config).subscribe(
      () => {
        this.customMenuConfig = deepClone(this.customMenuFormGroup.value);
        this.customMenuFormGroup.markAsPristine();
      }
    );
  }

  visibleMenuItemsControls(): Array<AbstractControl> {
    return this.menuItemsFormArray().controls.filter(c => this.showHiddenItems.value || c.value.visible);
  }

  removeCustomMenuItem(index: number) {
    const menuItemsArray = this.menuItemsFormArray();
    const actualIndex = this.actualItemIndex(index);
    const section: MenuItem = menuItemsArray.at(actualIndex).value;
    const pages = section.pages ?? [];
    const builtInPages = pages.filter(page => isDefaultMenuItem(page));
    menuItemsArray.removeAt(actualIndex);
    // Built-in pages can't be deleted, so they stay in the menu in place of their section, as hidden as it was.
    const keptControls: AbstractControl[] = builtInPages.map(page => this.fb.control(section.visible !== false ? page : {...page, visible: false}, []));
    keptControls.forEach((control, i) => menuItemsArray.insert(actualIndex + i, control));
    // Focus goes to the first page shown, else it stays on the neighbour the row picked.
    const shownPage = this.visibleMenuItemsControls().find(control => keptControls.includes(control));
    if (shownPage) {
      this.editor.pendingFocus.set(shownPage);
    }
    this.customMenuFormGroup.markAsDirty();
    if (pages.length) {
      this.notifySectionDeleted(section, builtInPages, pages.filter(page => !isDefaultMenuItem(page)));
    }
  }

  private notifySectionDeleted(section: MenuItem, keptPages: MenuItem[], deletedPages: MenuItem[]) {
    const names = (items: MenuItem[]) => items.map(item => this.editor.itemName(item)).join(', ');
    const message = [
      this.translate.instant('custom-menu.section-deleted', {name: this.editor.itemName(section)}),
      keptPages.length ? this.translate.instant('custom-menu.built-in-pages-moved-to-top-level', {pages: names(keptPages)}) : '',
      deletedPages.length ? this.translate.instant('custom-menu.custom-items-deleted-with-section', {items: names(deletedPages)}) : ''
    ].filter(part => !!part).join(' ');
    this.store.dispatch(new ActionNotificationShow({
      message,
      type: 'info',
      modern: true,
      target: 'customMenuConfig',
      duration: 6000,
      verticalPosition: 'bottom',
      horizontalPosition: 'center'
    }));
  }

  isCustom(menuItemControl: AbstractControl): boolean {
    return !menuItemControl.value.id;
  }

  addCustomMenuItem(index?: number) {
    this.dialog.open<AddCustomMenuItemDialogComponent, AddCustomMenuItemDialogData,
      CustomMenuItem>(AddCustomMenuItemDialogComponent, {
      disableClose: true,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data: {
        subItem: false,
        scope: this.customMenu.scope
      }
    }).afterClosed().subscribe((menuItem) => {
      if (menuItem) {
        const menuItemsArray = this.menuItemsFormArray();
        const menuItemControl = this.fb.control(menuItem, []);
        if (isDefined(index)) {
          const insertIndex = this.actualItemIndex(index) + 1;
          menuItemsArray.insert(insertIndex, menuItemControl);
        } else {
          menuItemsArray.push(menuItemControl);
          afterNextRender(() => {
            this.menuItemsContainer.nativeElement.scrollTop = this.menuItemsContainer.nativeElement.scrollHeight;
          }, {injector: this.injector});
        }
        this.customMenuFormGroup.markAsDirty();
      }
    });
  }

  private initEditor() {
    this.editor.init(this.menuItemsFormArray(), () => this.visibleMenuItemsControls());
  }

  private menuItemsFormArray(): UntypedFormArray {
    return this.customMenuFormGroup.get('items') as UntypedFormArray;
  }

  private actualItemIndex(index: number): number {
    const menuItem = this.visibleMenuItemsControls()[index];
    return this.menuItemsFormArray().controls.indexOf(menuItem);
  }

  private prepareMenuItemsFormArray(items: MenuItem[]): UntypedFormArray {
    const menuItemsControls: Array<AbstractControl> = [];
    items.forEach((item) => {
      menuItemsControls.push(this.fb.control(deepClone(item), []));
    });
    // Checked on the values: rows of collapsed or hidden items aren't rendered to check themselves.
    return this.fb.array(menuItemsControls, (array: AbstractControl) =>
      array.value.some(hasInvalidMenuItem) ? {invalidMenuItem: true} : null);
  }

  private computeMaxIconNameBlockWidth() {
    if (this.breakpointObserver.isMatched(MediaBreakpoints['gt-sm'])) {
      this.maxIconNameBlockWidth = 256;
    } else if (this.breakpointObserver.isMatched(MediaBreakpoints['gt-xs'])) {
      this.maxIconNameBlockWidth = 200;
    } else {
      this.maxIconNameBlockWidth = 0;
    }
  }

}
