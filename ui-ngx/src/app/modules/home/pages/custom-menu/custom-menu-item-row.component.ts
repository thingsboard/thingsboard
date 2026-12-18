// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import {
  afterNextRender,
  ChangeDetectorRef,
  Component,
  ElementRef,
  Injector,
  DestroyRef,
  effect,
  EventEmitter,
  forwardRef,
  Input,
  OnChanges,
  OnDestroy,
  OnInit,
  Output,
  Renderer2,
  SimpleChanges,
  ViewChild,
  ViewContainerRef,
  ViewEncapsulation
} from '@angular/core';
import {
  AbstractControl,
  ControlValueAccessor,
  NG_VALUE_ACCESSOR,
  UntypedFormArray,
  UntypedFormBuilder,
  UntypedFormGroup
} from '@angular/forms';
import {
  CMItemKind,
  cmItemKind,
  cmItemNameValidators,
  CMItemLinkType,
  CMItemType,
  cmLinkTypeTranslations,
  CMScope,
  CustomMenuItem,
  HomeMenuItem,
  HomeMenuItemType,
  homeMenuItemTypeTranslations,
  isDefaultMenuItem,
  isHomeMenuItem,
  MenuItem
} from '@shared/models/custom-menu.models';
import { TbPopoverService } from '@shared/components/popover.service';
import { TranslateService } from '@ngx-translate/core';
import { defaultMenuSection, MenuSection } from '@core/services/menu.models';
import { CustomTranslatePipe } from '@shared/pipe/custom-translate.pipe';
import { coerceBoolean } from '@shared/decorators/coercion';
import { MatButton, MatIconButton } from '@angular/material/button';
import { deepClone } from '@core/utils';
import { DefaultMenuItemPanelComponent } from '@home/pages/custom-menu/default-menu-item-panel.component';
import {
  AddCustomMenuItemDialogComponent,
  AddCustomMenuItemDialogData
} from '@home/pages/custom-menu/add-custom-menu-item.dialog.component';
import { MatDialog } from '@angular/material/dialog';
import { CustomMenuItemPanelComponent } from '@home/pages/custom-menu/custom-menu-item-panel.component';
import { Observable, Subscription } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DisplayPopoverConfig } from '@shared/components/popover.models';
import { CMContainer, CMMoveTarget, CustomMenuEditorService } from '@home/pages/custom-menu/custom-menu-editor.service';

@Component({
    selector: 'tb-custom-menu-item-row',
    templateUrl: './custom-menu-item-row.component.html',
    styleUrls: ['./custom-menu-item-row.component.scss'],
    providers: [
        {
            provide: NG_VALUE_ACCESSOR,
            useExisting: forwardRef(() => CustomMenuItemRowComponent),
            multi: true
        }
    ],
    encapsulation: ViewEncapsulation.None,
    standalone: false
})
export class CustomMenuItemRowComponent implements ControlValueAccessor, OnInit, OnDestroy, OnChanges {

  homeMenuItemTypeTranslations = homeMenuItemTypeTranslations;

  @Input()
  disabled: boolean;

  @Input()
  scope: CMScope;

  @Input()
  @coerceBoolean()
  showHidden = true;

  @Input()
  @coerceBoolean()
  childDrag = false;

  @Input()
  level = 0;

  @Input()
  maxIconNameBlockWidth = 256;

  @Input()
  hideItems: Observable<void>;

  @Input()
  control: AbstractControl;

  @Input()
  parentKind: CMItemKind | null = null;

  @Input()
  container: CMContainer;

  @ViewChild('actionsButton', {read: ElementRef})
  actionsButton: ElementRef<HTMLElement>;

  moveTargets: CMMoveTarget[] = [];

  @Output()
  menuItemRemoved = new EventEmitter();

  menuItemRowFormGroup: UntypedFormGroup;

  modelValue: MenuItem;

  isDefaultMenuItem = false;

  isHomeMenuItem = false;

  isCustomMenuItem = false;

  isCleanupEnabled = false;

  iconNameBlockWidth = '256px';

  kind: CMItemKind = 'item';

  pagesContainer: CMContainer | null = null;

  itemInfo: string;

  private defaultItemName: string;

  private defaultMenuSection: MenuSection;

  get itemName(): string {
    return this.isDefaultMenuItem ? this.defaultItemName : this.customTranslate.transform(this.menuItemRowFormGroup.get('name').value);
  }

  get itemNamePlaceholder(): string {
    return this.isDefaultMenuItem ? this.defaultItemName : this.translate.instant('custom-menu.menu-item-name');
  }

  get collapsed(): boolean {
    return !!this.control && this.editor.isCollapsed(this.control);
  }

  get notRenderedError(): string | null {
    if (!this.pagesContainer || !this.editor.hasNotRenderedErrors(this.pagesContainer)) {
      return null;
    }
    return this.collapsed ? 'custom-menu.collapsed-items-name-required' : 'custom-menu.hidden-items-name-required';
  }

  get canReorder(): boolean {
    return !this.disabled && !!this.control && !!this.container && this.container.visible().length > 1;
  }

  get canMove(): boolean {
    if (this.disabled || !this.container || this.parentKind === 'tabbed') {
      return false;
    }
    return this.kind === 'item' || this.kind === 'tabbed' || this.container.depth > 0;
  }

  prepareMoveTargets() {
    this.moveTargets = this.control && this.container ? this.editor.moveTargets(this.control, this.container) : [];
  }

  moveTargetName(target: CMMoveTarget): string {
    return target.container.parentControl
      ? this.editor.itemName(target.container.parentControl.value)
      : this.translate.instant('custom-menu.move-to-top-level');
  }

  moveTargetIcon(target: CMMoveTarget): string {
    const parent = target.container.parentControl?.value;
    if (!parent) {
      return 'vertical_align_top';
    }
    return parent.icon || defaultMenuSection(parent.id, this.scope === CMScope.SYSTEM)?.icon || 'folder';
  }

  moveBy(step: -1 | 1) {
    this.editor.pendingFocus.set(this.control);
    this.editor.moveBy(this.control, this.container, step);
  }

  moveTo(target: CMMoveTarget) {
    this.editor.pendingFocus.set(this.control);
    this.editor.moveToEnd(this.control, this.container, target.container);
  }

  get acceptsDropOnHeader(): boolean {
    return !this.disabled && this.kind === 'section' && !!this.pagesContainer && this.collapsed;
  }

  get pagesDragEnabled(): boolean {
    const count = this.visiblePagesControls().length;
    return !this.disabled && (count > 1 || (count === 1 && this.kind === 'section'));
  }

  private propagateChange = (_val: any) => {};

  private hideItemsSubscription: Subscription;

  constructor(private fb: UntypedFormBuilder,
              private cd: ChangeDetectorRef,
              private translate: TranslateService,
              private customTranslate: CustomTranslatePipe,
              private dialog: MatDialog,
              private popoverService: TbPopoverService,
              private renderer: Renderer2,
              private viewContainerRef: ViewContainerRef,
              private destroyRef: DestroyRef,
              readonly editor: CustomMenuEditorService,
              private injector: Injector,
              private elementRef: ElementRef<HTMLElement>) {
  }

  ngOnInit() {
    this.menuItemRowFormGroup = this.fb.group({
      visible: [true, []],
      icon: [null, []],
      name: [null, []],
      pages: this.fb.array([])
    });
    this.menuItemRowFormGroup.valueChanges.pipe(
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(
      () => this.updateModel()
    );
    this.updateIconNameBlockWidth();
    if (this.hideItems) {
      this.hideItemsSubscription = this.hideItems.subscribe(() => {
        if (!this.isHomeMenuItem && !this.disabled && this.modelValue.visible) {
          this.menuItemRowFormGroup.patchValue(
            {visible: false}, {emitEvent: true}
          );
        }
        if (this.pagesContainer && !this.disabled) {
          this.editor.hideNotRendered(this.pagesContainer);
        }
      });
    }
  }

  ngOnDestroy() {
    if (this.hideItemsSubscription) {
      this.hideItemsSubscription.unsubscribe();
    }
    if (this.pagesContainer) {
      this.editor.unregister(this.pagesContainer.id);
    }
  }

  // Rows can be reused after a move, so focus follows the signal rather than the row's creation.
  private focusIfPending = effect(() => {
    if (this.control && this.editor.pendingFocus() === this.control) {
      afterNextRender(() => {
        if (this.editor.pendingFocus() !== this.control) {
          return;
        }
        this.editor.pendingFocus.set(null);
        this.elementRef.nativeElement.scrollIntoView({block: 'nearest'});
        this.actionsButton?.nativeElement.focus({preventScroll: true});
      }, {injector: this.injector});
    }
  });

  ngOnChanges(changes: SimpleChanges): void {
    for (const propName of Object.keys(changes)) {
      const change = changes[propName];
      if (!change.firstChange && change.currentValue !== change.previousValue) {
        if (['level', 'childDrag', 'maxIconNameBlockWidth'].includes(propName)) {
          this.updateIconNameBlockWidth();
        }
      }
    }
  }

  registerOnChange(fn: any): void {
    this.propagateChange = fn;
  }

  registerOnTouched(_fn: any): void {
  }

  setDisabledState(isDisabled: boolean): void {
    this.disabled = isDisabled;
    if (isDisabled) {
      this.menuItemRowFormGroup.disable({emitEvent: false});
    } else {
      this.menuItemRowFormGroup.enable({emitEvent: false});
    }
  }

  writeValue(value: MenuItem): void {
    this.modelValue = value;
    this.menuItemRowFormGroup.patchValue(
      {
        visible: value.visible,
        icon: value.icon,
        name: value.name
      }, {emitEvent: false}
    );
    if (value.pages?.length) {
      this.menuItemRowFormGroup.setControl('pages', this.preparePagesFormArray(value.pages), {emitEvent: false});
    }
    if (isDefaultMenuItem(this.modelValue)) {
      this.defaultMenuSection = defaultMenuSection(this.modelValue.id, this.scope === CMScope.SYSTEM);
      this.isDefaultMenuItem = true;
      this.defaultItemName = this.translate.instant(this.defaultMenuSection.name);
      if (!value.icon) {
        this.menuItemRowFormGroup.patchValue({
          icon: this.defaultMenuSection.icon
        }, {emitEvent: false});
      }
      if (isHomeMenuItem(this.modelValue)) {
        this.isHomeMenuItem = true;
      }
    } else {
      this.isCustomMenuItem = true;
      const nameControl = this.menuItemRowFormGroup.get('name');
      nameControl.setValidators(cmItemNameValidators);
      nameControl.updateValueAndValidity({emitEvent: false});
      // A row recreated by a move keeps showing that the name is missing.
      if (nameControl.invalid) {
        nameControl.markAsTouched();
      }
    }
    this.kind = cmItemKind(value);
    this.updatePagesContainer();
    this.updateCleanupState();
    this.updateItemInfo();
    this.cd.markForCheck();
  }

  private updatePagesContainer() {
    if (this.control && (this.kind === 'section' || this.kind === 'tabbed')) {
      this.pagesContainer = {
        id: this.pagesContainer?.id ?? this.editor.newContainerId(),
        parentControl: this.control,
        depth: this.level + 1,
        array: () => this.pagesFormArray(),
        visible: () => this.visiblePagesControls()
      };
      this.editor.register(this.pagesContainer);
    }
  }

  edit($event: Event, matButton: MatIconButton) {
    if ($event) {
      $event.stopPropagation();
    }
    const trigger = matButton._elementRef.nativeElement;
    if (this.popoverService.hasPopover(trigger)) {
      this.popoverService.hidePopover(trigger);
    } else {
      const config: DisplayPopoverConfig<any> = {
        trigger,
        renderer: this.renderer,
        componentType: undefined,
        hostView: this.viewContainerRef,
        preferredPlacement: ['right', 'bottom', 'top'],
        context: {
          disabled: this.disabled,
          scope: this.scope,
          menuItem: deepClone(this.modelValue)
        },
        showCloseButton: false,
        popoverContentStyle: {padding: '16px 24px'},
        isModal: true
      };
      if (this.isDefaultMenuItem) {
        config.componentType = DefaultMenuItemPanelComponent;
        const defaultMenuItemPanelPopover = this.popoverService.displayPopover(config);
        defaultMenuItemPanelPopover.tbComponentRef.instance.popover = defaultMenuItemPanelPopover;
        defaultMenuItemPanelPopover.tbComponentRef.instance.defaultMenuItemApplied.subscribe((menuItem) => {
          defaultMenuItemPanelPopover.hide();
          this.afterMenuItemEdit(menuItem);
        });
      } else {
        config.componentType = CustomMenuItemPanelComponent;
        config.context.subItem = this.level > 0;
        const customMenuItemPanelPopover = this.popoverService.displayPopover(config);
        customMenuItemPanelPopover.tbComponentRef.instance.popover = customMenuItemPanelPopover;
        customMenuItemPanelPopover.tbComponentRef.instance.customMenuItemApplied.subscribe((menuItem) => {
          customMenuItemPanelPopover.hide();
          this.afterMenuItemEdit(menuItem);
        });
      }
    }
  }

  cleanup() {
    this.menuItemRowFormGroup.patchValue(
      {
        visible: true,
        icon: this.defaultMenuSection.icon,
        name: null
      }, {emitEvent: false}
    );
    this.modelValue.visible = true;
    delete this.modelValue.icon;
    delete this.modelValue.name;
    if (this.isHomeMenuItem) {
      (this.modelValue as HomeMenuItem).homeType = HomeMenuItemType.DEFAULT;
      delete (this.modelValue as HomeMenuItem).dashboardId;
      delete (this.modelValue as HomeMenuItem).hideDashboardToolbar;
    }
    this.updateModel();
  }

  delete() {
    // The row and its menu trigger go away, so focus moves to a neighbouring row, or to the section when none is left.
    const visible = this.container?.visible() ?? [];
    const index = visible.indexOf(this.control);
    const neighbour = visible[index + 1] ?? visible[index - 1] ?? this.container?.parentControl;
    if (neighbour) {
      this.editor.pendingFocus.set(neighbour);
    }
    this.menuItemRemoved.emit();
  }

  visiblePagesControls(): Array<AbstractControl> {
    return this.pagesFormArray().controls.filter(c => this.showHidden || c.value.visible);
  }

  removeCustomPage(index: number) {
    this.pagesFormArray().removeAt(this.pagesFormArray().controls.indexOf(this.visiblePagesControls()[index]));
  }

  addCustomPage(button: MatButton) {
    this.dialog.open<AddCustomMenuItemDialogComponent, AddCustomMenuItemDialogData,
      CustomMenuItem>(AddCustomMenuItemDialogComponent, {
      disableClose: true,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data: {
        subItem: true,
        scope: this.scope
      }
    }).afterClosed().subscribe((page) => {
      if (page) {
        const pagesArray = this.pagesFormArray();
        const pageControl = this.fb.control(page, []);
        pagesArray.push(pageControl);
        afterNextRender(() => {
          button._elementRef.nativeElement.scrollIntoView({block: 'nearest'});
        }, {injector: this.injector});
      }
    });
  }

  private afterMenuItemEdit(menuItem: MenuItem) {
    this.menuItemRowFormGroup.patchValue(
      {
        visible: menuItem.visible,
        icon: menuItem.icon || (this.isDefaultMenuItem ? this.defaultMenuSection.icon : null),
        name: menuItem.name
      }, {emitEvent: false}
    );
    if (this.isHomeMenuItem) {
      const homeMenuItem = menuItem as HomeMenuItem;
      (this.modelValue as HomeMenuItem).homeType = homeMenuItem.homeType;
      if (homeMenuItem.homeType === HomeMenuItemType.DEFAULT) {
        delete (this.modelValue as HomeMenuItem).dashboardId;
        delete (this.modelValue as HomeMenuItem).hideDashboardToolbar;
      } else {
        (this.modelValue as HomeMenuItem).dashboardId = homeMenuItem.dashboardId;
        (this.modelValue as HomeMenuItem).hideDashboardToolbar = homeMenuItem.hideDashboardToolbar;
      }
    } else if (this.isCustomMenuItem) {
      const customMenuItem = menuItem as CustomMenuItem;
      if (customMenuItem.menuItemType === CMItemType.LINK) {
        (this.modelValue as CustomMenuItem).linkType = customMenuItem.linkType;
        if (customMenuItem.linkType === CMItemLinkType.URL) {
          (this.modelValue as CustomMenuItem).url = customMenuItem.url;
          (this.modelValue as CustomMenuItem).setAccessToken = customMenuItem.setAccessToken;
          delete (this.modelValue as CustomMenuItem).dashboardId;
          delete (this.modelValue as CustomMenuItem).hideDashboardToolbar;
        } else {
          (this.modelValue as CustomMenuItem).dashboardId = customMenuItem.dashboardId;
          (this.modelValue as CustomMenuItem).hideDashboardToolbar = customMenuItem.hideDashboardToolbar;
          delete (this.modelValue as CustomMenuItem).url;
          delete (this.modelValue as CustomMenuItem).setAccessToken;
        }
      }
    }
    this.updateModel();
  }

  private updateIconNameBlockWidth() {
    if (this.maxIconNameBlockWidth) {
      let width = this.maxIconNameBlockWidth;
      if (this.childDrag) {
        width -= 24;
      } else {
        width += 12;
      }
      width -= this.level * 16;
      this.iconNameBlockWidth = width + 'px';
    } else {
      this.iconNameBlockWidth = '100%';
    }
  }

  private updateCleanupState() {
    if (this.isDefaultMenuItem) {
      this.isCleanupEnabled = !this.modelValue.visible ||
        !!this.modelValue.name ||
        !!this.modelValue.icon ||
        (this.isHomeMenuItem && (this.modelValue as HomeMenuItem).homeType !== HomeMenuItemType.DEFAULT);
    }
  }

  private updateItemInfo() {
    if (this.isHomeMenuItem) {
      this.itemInfo = this.translate.instant(this.homeMenuItemTypeTranslations.get((this.modelValue as HomeMenuItem).homeType));
    } else if (this.isCustomMenuItem) {
      if ((this.modelValue as CustomMenuItem).menuItemType === CMItemType.SECTION) {
        this.itemInfo = this.translate.instant('custom-menu.item-type-section');
      } else {
        this.itemInfo = this.translate.instant('custom-menu.item-type-link') + ': ' +
          this.translate.instant(cmLinkTypeTranslations.get((this.modelValue as CustomMenuItem).linkType));
      }
    } else {
      this.itemInfo = '';
    }
  }

  private updateModel() {
    this.modelValue.visible = this.menuItemRowFormGroup.get('visible').value;
    const name = this.menuItemRowFormGroup.get('name').value;
    if (name) {
      this.modelValue.name = name;
    } else {
      delete this.modelValue.name;
    }
    let icon = this.menuItemRowFormGroup.get('icon').value;
    if (this.isDefaultMenuItem) {
      if (this.defaultMenuSection.icon === icon) {
        icon = null;
      }
    }
    if (icon) {
      this.modelValue.icon = icon;
    } else {
      delete this.modelValue.icon;
    }
    const pages: MenuItem[] = this.menuItemRowFormGroup.get('pages').value;
    // An emptied built-in section keeps its page list, so new default pages can join it on load.
    if (pages?.length || (this.kind === 'section' && this.isDefaultMenuItem)) {
      this.modelValue.pages = pages ?? [];
    } else {
      delete this.modelValue.pages;
    }
    this.updateCleanupState();
    this.updateItemInfo();
    this.propagateChange(this.modelValue);
  }

  private pagesFormArray(): UntypedFormArray {
    return this.menuItemRowFormGroup.get('pages') as UntypedFormArray;
  }

  private preparePagesFormArray(pages: MenuItem[]): UntypedFormArray {
    const pagesControls: Array<AbstractControl> = [];
    pages.forEach((page) => {
      pagesControls.push(this.fb.control(page, []));
    });
    return this.fb.array(pagesControls);
  }

}
