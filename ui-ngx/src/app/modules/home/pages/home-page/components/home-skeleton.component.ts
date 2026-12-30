// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

export type HomeSkeletonShape = 'alarms' | 'devices' | 'notifications' | 'activity' | 'dashboards' | 'links' | 'usage'
  | 'system' | 'system-cluster' | 'install' | 'license' | 'get-started-sys-admin' | 'qr';

type Width = number | string;

type Part =
  {kind: 'bar'; width: Width; end?: boolean}
  | {kind: 'dot'; size: number; end?: boolean}
  | {kind: 'block'; width: Width; height: Width}
  | {kind: 'stack'; parts: Part[]};

type Section =
  {kind: 'tiles'; count: number}
  | {kind: 'rows'; rows: Part[][]; head?: Part[]; look?: 'tall' | 'plain'}
  | {kind: 'chart'}
  | {kind: 'foot'}
  | {kind: 'kicker'; width: number}
  | {kind: 'part'; part: Part};

const bar = (width: Width, end = false): Part => ({kind: 'bar', width, end});
const dot = (size: number, end = false): Part => ({kind: 'dot', size, end});
const block = (width: Width, height: Width): Part => ({kind: 'block', width, height});
const stack = (...parts: Part[]): Part => ({kind: 'stack', parts});
const rows = (widths: string[], cells: (width: string, index: number) => Part[], head?: Part[], look?: 'tall' | 'plain'): Section =>
  ({kind: 'rows', rows: widths.map((width, index) => cells(width, index)), head, look});

const SHAPES: Record<HomeSkeletonShape, Section[]> = {
  alarms: [
    {kind: 'tiles', count: 2},
    rows(['30%', '24%', '34%', '26%', '28%'], width => [dot(16), bar(width), bar('16%'), bar(36, true), dot(20)],
      [bar(56), bar('12%'), bar('12%'), bar(48, true)]),
    {kind: 'foot'}
  ],
  devices: [
    {kind: 'tiles', count: 2},
    rows(['34%', '28%', '38%', '30%', '32%'], width => [bar(width), bar('20%'), dot(10), bar(40, true)],
      [bar(40), bar('14%'), bar(72, true)]),
    {kind: 'foot'}
  ],
  notifications: [
    rows(['72%', '60%', '80%', '56%', '66%'], (width, index) =>
      [dot(32), stack(bar(width), bar(['44%', '36%', '52%', '40%', '30%'][index])), bar(28, true)], undefined, 'tall'),
    {kind: 'foot'}
  ],
  activity: [
    {kind: 'chart'}
  ],
  dashboards: [
    rows(['46%', '38%', '52%', '34%', '42%'], width => [dot(16), bar(width), bar(48, true)], [bar(40), bar(72, true)]),
    {kind: 'foot'}
  ],
  links: [
    rows(['48%', '60%', '40%'], width => [block(20, 20), bar(width)], undefined, 'plain')
  ],
  usage: [
    {kind: 'kicker', width: 64},
    rows(['34%', '28%', '24%', '38%', '30%'], width => [bar(width), bar(48), bar('28%', true)], undefined, 'plain')
  ],
  system: [
    {kind: 'tiles', count: 3},
    {kind: 'chart'}
  ],
  'system-cluster': [
    rows(['30%', '26%', '34%', '28%', '32%', '24%'], width => [bar(width), bar('18%'), bar(36, true), bar(36), bar(36)],
      [bar(64), bar('12%'), bar(28, true), bar(28), bar(28)])
  ],
  install: [
    {kind: 'tiles', count: 6},
    {kind: 'kicker', width: 80},
    rows(['40%', '52%', '34%'], width => [dot(16), bar(width)], undefined, 'plain')
  ],
  license: [
    {kind: 'part', part: block('100%', 72)},
    rows(['30%', '24%', '36%', '28%', '20%'], width => [bar(width), bar(56), bar('30%', true)], undefined, 'plain')
  ],
  qr: [
    {kind: 'part', part: block('100%', '100%')}
  ],
  'get-started-sys-admin': [
    {kind: 'part', part: block('100%', 6)},
    {kind: 'kicker', width: 160},
    rows(['50%', '38%', '44%', '56%', '40%', '48%', '36%'], width => [dot(22), bar(width)], undefined, 'plain')
  ]
};

@Component({
  selector: 'tb-home-skeleton',
  template: `
    <ng-template #partTpl let-part>
      @switch (part.kind) {
        @case ('bar') {
          <i class="tb-sk-bar" [class.end]="part.end" [style.width]="size(part.width)"></i>
        }
        @case ('dot') {
          <i class="tb-sk-dot" [class.end]="part.end" [style.width.px]="part.size" [style.height.px]="part.size"></i>
        }
        @case ('block') {
          <i class="tb-sk-block" [style.width]="size(part.width)" [style.height]="size(part.height)"></i>
        }
        @case ('stack') {
          <span class="tb-sk-stack">
            @for (child of part.parts; track $index) {
              <ng-container *ngTemplateOutlet="partTpl; context: {$implicit: child}"></ng-container>
            }
          </span>
        }
      }
    </ng-template>
    @for (section of sections(); track $index) {
      @switch (section.kind) {
        @case ('tiles') {
          <span class="tb-sk-tiles">
            @for (tile of tiles(section); track $index) {
              <i class="tb-sk-tile"></i>
            }
          </span>
        }
        @case ('rows') {
          <span class="tb-sk-rows" [class.tall]="look(section) === 'tall'" [class.plain]="look(section) === 'plain'">
            @if (head(section); as head) {
              <span class="tb-sk-row tb-sk-head">
                @for (part of head; track $index) {
                  <ng-container *ngTemplateOutlet="partTpl; context: {$implicit: part}"></ng-container>
                }
              </span>
            }
            @for (row of rowsOf(section); track $index) {
              <span class="tb-sk-row">
                @for (part of row; track $index) {
                  <ng-container *ngTemplateOutlet="partTpl; context: {$implicit: part}"></ng-container>
                }
              </span>
            }
          </span>
        }
        @case ('chart') {
          <span class="tb-sk-chart">
            <span class="tb-sk-chart-plot"><i></i><i></i><i></i><i></i></span>
            <span class="tb-sk-chart-x">
              @for (label of chartLabels; track $index) {
                <i class="tb-sk-bar" style="width: 36px"></i>
              }
            </span>
          </span>
        }
        @case ('foot') {
          <span class="tb-sk-foot"><i class="tb-sk-bar" style="width: 84px"></i><i class="tb-sk-bar end" style="width: 56px"></i></span>
        }
        @case ('kicker') {
          <span class="tb-sk-kicker"><i class="tb-sk-bar" [style.width.px]="kickerWidth(section)"></i></span>
        }
        @case ('part') {
          <ng-container *ngTemplateOutlet="partTpl; context: {$implicit: partOf(section)}"></ng-container>
        }
      }
    }
  `,
  styleUrls: ['./home-skeleton.component.scss'],
  host: {
    'class': 'tb-sk',
    'aria-hidden': 'true',
    '[style.--sk-delay.ms]': 'delay()'
  },
  standalone: false,
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class HomeSkeletonComponent {

  shape = input.required<HomeSkeletonShape>();

  delay = input(400);

  readonly sections = computed(() => SHAPES[this.shape()]);

  readonly chartLabels = [0, 1, 2, 3, 4];

  size(value: Width): string {
    return typeof value === 'number' ? `${value}px` : value;
  }

  tiles(section: Section): number[] {
    return section.kind === 'tiles' ? Array.from({length: section.count}, (_, index) => index) : [];
  }

  rowsOf(section: Section): Part[][] {
    return section.kind === 'rows' ? section.rows : [];
  }

  head(section: Section): Part[] | null {
    return section.kind === 'rows' ? section.head ?? null : null;
  }

  look(section: Section): string | null {
    return section.kind === 'rows' ? section.look ?? null : null;
  }

  kickerWidth(section: Section): number {
    return section.kind === 'kicker' ? section.width : 0;
  }

  partOf(section: Section): Part | null {
    return section.kind === 'part' ? section.part : null;
  }
}
