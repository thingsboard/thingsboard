// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, DestroyRef, ElementRef, inject, OnDestroy, OnInit, ViewChild, ViewEncapsulation } from '@angular/core';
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
  isDefaultMenuConfig,
  MenuItem
} from '@shared/models/custom-menu.models';
import { AbstractControl, FormControl, UntypedFormArray, UntypedFormBuilder, UntypedFormGroup } from '@angular/forms';
import { CustomMenuService } from '@core/http/custom-menu.service';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { Operation, Resource } from '@shared/models/security.models';
import { HasDirtyFlag } from '@core/guards/confirm-on-exit.guard';
import { CdkDragDrop } from '@angular/cdk/drag-drop';
import { deepClone, isDefined } from '@core/utils';
import {
  AddCustomMenuItemDialogComponent,
  AddCustomMenuItemDialogData
} from '@home/pages/custom-menu/add-custom-menu-item.dialog.component';
import { BreakpointObserver } from '@angular/cdk/layout';
import { MediaBreakpoints } from '@shared/models/constants';
import { Subject, Subscription } from 'rxjs';
import { CustomMenuEditorService } from '@home/pages/custom-menu/custom-menu-editor.service';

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

  get dragEnabled(): boolean {
    return !this.readonly && this.visibleMenuItemsControls().length > 1;
  }

  private aiAssistantPanelService = inject(AiAssistantPanelService);
  private destroyRef = inject(DestroyRef);
  readonly editor = inject(CustomMenuEditorService);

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

  menuItemDrop(event: CdkDragDrop<string[]>) {
    const menuItemsArray = this.menuItemsFormArray();
    const menuItem = this.visibleMenuItemsControls()[event.previousIndex];
    const previousIndex = this.actualItemIndex(event.previousIndex);
    const currentIndex = this.actualItemIndex(event.currentIndex);
    menuItemsArray.removeAt(previousIndex);
    menuItemsArray.insert(currentIndex, menuItem);
    this.customMenuFormGroup.markAsDirty();
  }

  visibleMenuItemsControls(): Array<AbstractControl> {
    return this.menuItemsFormArray().controls.filter(c => this.showHiddenItems.value || c.value.visible);
  }

  removeCustomMenuItem(index: number) {
    this.menuItemsFormArray().removeAt(this.actualItemIndex(index));
    this.customMenuFormGroup.markAsDirty();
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
          setTimeout(() => {
            this.menuItemsContainer.nativeElement.scrollTop = this.menuItemsContainer.nativeElement.scrollHeight;
          }, 0);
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
    return this.fb.array(menuItemsControls);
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
