// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { computed, DestroyRef, DOCUMENT, inject, Injectable, NgZone, signal } from '@angular/core';
import { AbstractControl, UntypedFormArray } from '@angular/forms';
import { LiveAnnouncer } from '@angular/cdk/a11y';
import { TranslateService } from '@ngx-translate/core';
import { CdkDrag, CdkDragDrop, CdkDropList, moveItemInArray } from '@angular/cdk/drag-drop';
import {
  canPlaceMenuItem,
  cmItemKind,
  hasInvalidMenuItem,
  hiddenMenuItem,
  isDefaultMenuItem,
  MenuItem
} from '@shared/models/custom-menu.models';
import { menuSectionMap } from '@core/services/menu.models';
import { UtilsService } from '@core/services/utils.service';
import { isEqual, isNotEmptyStr } from '@core/utils';

export interface CMContainer {
  id: string;
  parentControl: AbstractControl | null;
  depth: number;
  array: () => UntypedFormArray;
  visible: () => AbstractControl[];
}

export interface CMMoveTarget {
  container: CMContainer;
  current: boolean;
}

export const CM_ROOT_CONTAINER_ID = 'cm-root';

@Injectable()
export class CustomMenuEditorService {

  private translate = inject(TranslateService);
  private utils = inject(UtilsService);
  private announcer = inject(LiveAnnouncer);
  private document = inject(DOCUMENT);

  private root: CMContainer;
  private registry = signal<ReadonlyMap<string, CMContainer>>(new Map());
  private collapseMode = signal<'collapsed' | 'expanded'>('collapsed');
  private collapseExceptions = signal<ReadonlySet<AbstractControl>>(new Set());
  private nextId = 0;
  private pointer = {x: 0, y: 0};
  private dragStarting = false;
  private announceTimer: ReturnType<typeof setTimeout> | undefined;

  readonly containers = computed(() => [...this.registry().values()]);
  // CDK takes the first connected list under the pointer in this order, so nested lists go first.
  readonly dropListIds = computed(() => [...this.containers()]
    .sort((a, b) => b.depth - a.depth)
    .map(c => this.listId(c))
    .filter((id): id is string => !!id));
  readonly dragging = signal<{control: AbstractControl; source: CMContainer} | null>(null);
  readonly dragHeight = signal(0);
  readonly pendingFocus = signal<AbstractControl | null>(null);

  constructor() {
    // Captured before CDK's own move handler, so enterPredicate sees the current pointer.
    const track = (event: PointerEvent) => {
      this.pointer = {x: event.clientX, y: event.clientY};
      this.dragStarting = false;
    };
    // Only plain fields change, so moves don't need to run change detection.
    inject(NgZone).runOutsideAngular(() => this.document.addEventListener('pointermove', track, true));
    inject(DestroyRef).onDestroy(() => {
      this.document.removeEventListener('pointermove', track, true);
      clearTimeout(this.announceTimer);
    });
  }

  init(root: UntypedFormArray, rootVisible: () => AbstractControl[]): void {
    this.root = {id: CM_ROOT_CONTAINER_ID, parentControl: null, depth: 0, array: () => root, visible: rootVisible};
    this.registry.set(new Map([[CM_ROOT_CONTAINER_ID, this.root]]));
  }

  rootContainer(): CMContainer {
    return this.root;
  }

  // Rows of a collapsed list, and of hidden items while they aren't shown, aren't rendered:
  // they miss the hide event and can't show their errors, so both are handled on their values.
  private notRendered(container: CMContainer): AbstractControl[] {
    const rendered = container.parentControl && this.isCollapsed(container.parentControl) ? [] : container.visible();
    return container.array().controls.filter(control => !rendered.includes(control));
  }

  hideNotRendered(container: CMContainer): void {
    for (const control of this.notRendered(container)) {
      const hidden = hiddenMenuItem(control.value);
      if (!isEqual(hidden, control.value)) {
        control.setValue(hidden);
        this.root.array().markAsDirty();
      }
    }
  }

  hasNotRenderedErrors(container: CMContainer): boolean {
    return this.notRendered(container).some(control => hasInvalidMenuItem(control.value));
  }

  listId(container: CMContainer): string | null {
    if (!container.parentControl || !this.isCollapsed(container.parentControl)) {
      return container.id;
    }
    return cmItemKind(container.parentControl.value) === 'section' ? this.collapsedListId(container) : null;
  }

  collapsedListId(container: CMContainer): string {
    return container.id + '-collapsed';
  }

  drop(event: CdkDragDrop<CMContainer, CMContainer, AbstractControl>): void {
    this.move(event.item.data, event.previousContainer.data, event.container.data, event.currentIndex);
  }

  dropToEnd(event: CdkDragDrop<CMContainer, CMContainer, AbstractControl>): void {
    this.moveToEnd(event.item.data, event.previousContainer.data, event.container.data);
  }

  newContainerId(): string {
    return `cm-${++this.nextId}`;
  }

  register(container: CMContainer): void {
    this.registry.update(map => new Map(map).set(container.id, container));
  }

  unregister(id: string): void {
    this.registry.update(map => {
      const result = new Map(map);
      result.delete(id);
      return result;
    });
  }

  // CDK computes sibling shifts from the placeholder's size, so the drop slot must match the dragged row.
  measureDrag(event: PointerEvent) {
    const dragged = (event.target as HTMLElement).closest<HTMLElement>('.cdk-drag');
    if (dragged) {
      this.dragHeight.set(dragged.offsetHeight);
    }
  }

  isCollapsed(control: AbstractControl): boolean {
    const exception = this.collapseExceptions().has(control);
    return this.collapseMode() === 'collapsed' ? !exception : exception;
  }

  toggle(control: AbstractControl): void {
    this.collapseExceptions.update(set => {
      const result = new Set(set);
      if (!result.delete(control)) {
        result.add(control);
      }
      return result;
    });
  }

  expand(control: AbstractControl): void {
    if (this.isCollapsed(control)) {
      this.toggle(control);
    }
  }

  expandAll(): void {
    this.collapseMode.set('expanded');
    this.collapseExceptions.set(new Set());
  }

  collapseAll(): void {
    this.collapseMode.set('collapsed');
    this.collapseExceptions.set(new Set());
  }

  canEnter(control: AbstractControl, source: CMContainer, target: CMContainer): boolean {
    return canPlaceMenuItem(control.value, this.parentOf(source), this.parentOf(target), source === target);
  }

  startDrag(control: AbstractControl, source: CMContainer): void {
    this.dragging.set({control, source});
    this.dragStarting = true;
  }

  // An outer list also lies under the pointer, so it refuses while a nested list there would take the item.
  // At drag start CDK asks every list once and later measures only those that accepted, so all accept then.
  readonly enterPredicate = (drag: CdkDrag<AbstractControl>, drop: CdkDropList<CMContainer>): boolean => {
    const source = drag.dropContainer.data;
    if (!drop.data || !source || !this.canEnter(drag.data, source, drop.data)) {
      return false;
    }
    return this.dragStarting || !this.nestedListTakes(drag, drop);
  };

  // A collapsed section that takes the item keeps its place only when the slot is next to it, so its header can be dropped on;
  // a farther slot (CDK puts an item that comes back at the end) still moves to the pointer.
  // Rows are found on screen: CDK sorts with transforms, so the DOM order is stale.
  readonly sortPredicate = (_index: number, drag: CdkDrag<AbstractControl>, drop: CdkDropList<CMContainer>): boolean => {
    const row = this.document.elementFromPoint(this.pointer.x, this.pointer.y)?.closest('.cdk-drag');
    const items = drop.getSortedItems();
    const header = items.find(item => item.element.nativeElement === row);
    const pages = header && header !== drag && this.isCollapsed(header.data) ? this.containerOf(header.data) : undefined;
    const source = drag.dropContainer.data;
    if (!pages || !this.listId(pages) || !source || !this.canEnter(drag.data, source, pages)) {
      return true;
    }
    const slot = drag.getPlaceholderElement().getBoundingClientRect();
    const headerRect = header.element.nativeElement.getBoundingClientRect();
    const [from, to] = slot.top < headerRect.top ? [slot.bottom, headerRect.top] : [headerRect.bottom, slot.top];
    return items.some(item => {
      const rect = item.element.nativeElement.getBoundingClientRect();
      return item !== drag && item !== header && rect.top >= from && rect.bottom <= to;
    });
  };

  canDropInto(container: CMContainer | null): boolean {
    const dragging = this.dragging();
    return !!container && !!dragging && container !== dragging.source && this.canEnter(dragging.control, dragging.source, container);
  }

  move(control: AbstractControl, source: CMContainer, target: CMContainer, toVisibleIndex: number): boolean {
    const fromIndex = source.array().controls.indexOf(control);
    if (fromIndex < 0) {
      return false;
    }
    if (source === target) {
      return this.reorder(control, target, toVisibleIndex);
    }
    const targetArray = target.array();
    const neighbours = target.visible();
    const anchor = neighbours[toVisibleIndex];
    let toIndex: number;
    if (anchor) {
      toIndex = targetArray.controls.indexOf(anchor);
    } else if (neighbours.length) {
      toIndex = targetArray.controls.indexOf(neighbours[neighbours.length - 1]) + 1;
    } else {
      toIndex = targetArray.length;
    }
    this.applyMove(control, source, fromIndex, target, toIndex);
    return true;
  }

  // Hidden items that aren't shown keep their places and the shown ones are reordered among the places they hold,
  // so moving an item down and back up restores the order.
  private reorder(control: AbstractControl, container: CMContainer, toVisibleIndex: number): boolean {
    const visible = container.visible();
    const fromVisibleIndex = visible.indexOf(control);
    if (fromVisibleIndex < 0 || fromVisibleIndex === toVisibleIndex) {
      return false;
    }
    const array = container.array();
    const places = visible.map(item => array.controls.indexOf(item));
    const reordered = [...visible];
    moveItemInArray(reordered, fromVisibleIndex, toVisibleIndex);
    places.forEach((place, i) => array.setControl(place, reordered[i], {emitEvent: false}));
    array.updateValueAndValidity();
    this.afterMove(control, container, container);
    return true;
  }

  canMoveBy(control: AbstractControl, container: CMContainer, step: -1 | 1): boolean {
    const visible = container.visible();
    const toVisibleIndex = visible.indexOf(control) + step;
    return toVisibleIndex >= 0 && toVisibleIndex < visible.length;
  }

  // Keyboard alternative to dragging within a list.
  moveBy(control: AbstractControl, container: CMContainer, step: -1 | 1): void {
    if (this.canMoveBy(control, container, step)) {
      this.move(control, container, container, container.visible().indexOf(control) + step);
    }
  }

  moveToEnd(control: AbstractControl, source: CMContainer, target: CMContainer): void {
    const fromIndex = source.array().controls.indexOf(control);
    if (fromIndex < 0 || source === target) {
      return;
    }
    this.applyMove(control, source, fromIndex, target, target.array().length);
  }

  moveTargets(control: AbstractControl, source: CMContainer): CMMoveTarget[] {
    const result: CMMoveTarget[] = [];
    const visit = (container: CMContainer) => {
      if (container === source || this.canEnter(control, source, container)) {
        result.push({container, current: container === source});
      }
      for (const child of container.array().controls) {
        const childContainer = this.containerOf(child);
        if (childContainer && child !== control) {
          visit(childContainer);
        }
      }
    };
    if (this.root) {
      visit(this.root);
    }
    return result;
  }

  itemName(item: MenuItem | null): string {
    if (!item) {
      return '';
    }
    if (isNotEmptyStr(item.name)) {
      return this.utils.customTranslation(item.name);
    }
    const section = isDefaultMenuItem(item) ? menuSectionMap.get(item.id) : null;
    // An unnamed item is called as its name field's placeholder, so labels and announcements never lose the name.
    return this.translate.instant(section ? section.name : 'custom-menu.menu-item-name');
  }

  private applyMove(control: AbstractControl, source: CMContainer, fromIndex: number, target: CMContainer, toIndex: number) {
    source.array().removeAt(fromIndex);
    target.array().insert(toIndex, control);
    this.afterMove(control, source, target);
  }

  private afterMove(control: AbstractControl, source: CMContainer, target: CMContainer) {
    this.root.array().markAsDirty();
    if (target.parentControl) {
      this.expand(target.parentControl);
    }
    const name = this.itemName(control.value);
    const parent = this.parentOf(target);
    let message: string;
    if (source === target) {
      const visible = target.visible();
      message = this.translate.instant('custom-menu.moved-to-position',
        {name, position: visible.indexOf(control) + 1, count: visible.length});
    } else if (parent) {
      message = this.translate.instant('custom-menu.moved-to', {name, target: this.itemName(parent)});
    } else {
      message = this.translate.instant('custom-menu.moved-to-top-level', {name});
    }
    // Focus goes back to the row's menu button and its name is read first, so the message waits for it.
    this.announcer.clear();
    clearTimeout(this.announceTimer);
    this.announceTimer = setTimeout(() => this.announcer.announce(message, 'polite'), 500);
  }

  private nestedListTakes(drag: CdkDrag<AbstractControl>, drop: CdkDropList<CMContainer>): boolean {
    const source = drag.dropContainer.data;
    const dropElement = drop.element.nativeElement;
    let list = this.document.elementFromPoint(this.pointer.x, this.pointer.y)?.closest('.cdk-drop-list');
    while (list && list !== dropElement && dropElement.contains(list)) {
      const container = this.containers().find(c => this.listId(c) === list.id);
      if (container && source && this.canEnter(drag.data, source, container)) {
        return true;
      }
      list = list.parentElement?.closest('.cdk-drop-list');
    }
    return false;
  }

  private containerOf(control: AbstractControl): CMContainer | undefined {
    return this.containers().find(c => c.parentControl === control);
  }

  private parentOf(container: CMContainer): MenuItem | null {
    return container.parentControl ? container.parentControl.value : null;
  }
}
