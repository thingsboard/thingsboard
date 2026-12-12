// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { computed, DestroyRef, DOCUMENT, inject, Injectable, signal } from '@angular/core';
import { AbstractControl, UntypedFormArray } from '@angular/forms';
import { LiveAnnouncer } from '@angular/cdk/a11y';
import { TranslateService } from '@ngx-translate/core';
import { CdkDrag, CdkDragDrop, CdkDropList } from '@angular/cdk/drag-drop';
import { canPlaceMenuItem, cmItemKind, isDefaultMenuItem, MenuItem } from '@shared/models/custom-menu.models';
import { menuSectionMap } from '@core/services/menu.models';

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
  private announcer = inject(LiveAnnouncer);
  private document = inject(DOCUMENT);

  private root: CMContainer;
  private registry = signal<ReadonlyMap<string, CMContainer>>(new Map());
  private collapseMode = signal<'collapsed' | 'expanded'>('collapsed');
  private collapseExceptions = signal<ReadonlySet<AbstractControl>>(new Set());
  private nextId = 0;
  private pointer = {x: 0, y: 0};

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
    const track = (event: PointerEvent) => this.pointer = {x: event.clientX, y: event.clientY};
    this.document.addEventListener('pointermove', track, true);
    inject(DestroyRef).onDestroy(() => this.document.removeEventListener('pointermove', track, true));
  }

  init(root: UntypedFormArray, rootVisible: () => AbstractControl[]): void {
    this.root = {id: CM_ROOT_CONTAINER_ID, parentControl: null, depth: 0, array: () => root, visible: rootVisible};
    this.registry.set(new Map([[CM_ROOT_CONTAINER_ID, this.root]]));
  }

  rootContainer(): CMContainer {
    return this.root;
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

  // An outer list also lies under the pointer, so it refuses while a nested list there would take the item.
  // Lists not under the pointer (CDK asks all of them at drag start) stay eligible.
  readonly enterPredicate = (drag: CdkDrag<AbstractControl>, drop: CdkDropList<CMContainer>): boolean => {
    const source = drag.dropContainer.data;
    if (!drop.data || !source || !this.canEnter(drag.data, source, drop.data)) {
      return false;
    }
    const dropElement = drop.element.nativeElement;
    let list = this.document.elementFromPoint(this.pointer.x, this.pointer.y)?.closest('.cdk-drop-list');
    while (list && list !== dropElement && dropElement.contains(list)) {
      const container = this.containers().find(c => this.listId(c) === list.id);
      if (container && this.canEnter(drag.data, source, container)) {
        return false;
      }
      list = list.parentElement?.closest('.cdk-drop-list');
    }
    return true;
  };

  canDropInto(container: CMContainer | null): boolean {
    const dragging = this.dragging();
    return !!container && !!dragging && container !== dragging.source && this.canEnter(dragging.control, dragging.source, container);
  }

  move(control: AbstractControl, source: CMContainer, target: CMContainer, toVisibleIndex: number): boolean {
    const sourceArray = source.array();
    const fromIndex = sourceArray.controls.indexOf(control);
    if (fromIndex < 0) {
      return false;
    }
    const targetArray = target.array();
    const neighbours = target.visible().filter(c => c !== control);
    const anchor = neighbours[toVisibleIndex];
    const withoutItem = targetArray.controls.filter(c => c !== control);
    let toIndex: number;
    if (anchor) {
      toIndex = withoutItem.indexOf(anchor);
    } else if (neighbours.length) {
      toIndex = withoutItem.indexOf(neighbours[neighbours.length - 1]) + 1;
    } else {
      toIndex = withoutItem.length;
    }
    if (source === target && toIndex === fromIndex) {
      return false;
    }
    this.applyMove(control, source, fromIndex, target, toIndex);
    return true;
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
    if (item.name) {
      return item.name;
    }
    const section = isDefaultMenuItem(item) ? menuSectionMap.get(item.id) : null;
    return section ? this.translate.instant(section.name) : '';
  }

  private applyMove(control: AbstractControl, source: CMContainer, fromIndex: number, target: CMContainer, toIndex: number) {
    source.array().removeAt(fromIndex);
    target.array().insert(toIndex, control);
    this.root.array().markAsDirty();
    if (target.parentControl) {
      this.expand(target.parentControl);
    }
    const name = this.itemName(control.value);
    const parent = this.parentOf(target);
    const message = parent
      ? this.translate.instant('custom-menu.moved-to', {name, target: this.itemName(parent)})
      : this.translate.instant('custom-menu.moved-to-top-level', {name});
    this.announcer.announce(message, 'polite');
  }

  private containerOf(control: AbstractControl): CMContainer | undefined {
    return this.containers().find(c => c.parentControl === control);
  }

  private parentOf(container: CMContainer): MenuItem | null {
    return container.parentControl ? container.parentControl.value : null;
  }
}
