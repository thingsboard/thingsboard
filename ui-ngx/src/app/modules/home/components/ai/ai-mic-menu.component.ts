// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  inject,
  input,
  NgZone,
  OnDestroy,
  output,
  signal,
  viewChild,
  viewChildren
} from '@angular/core';
import { MatMenu, MatMenuItem } from '@angular/material/menu';
import { guid } from '@core/utils';
import { aiFollower, AiMicInput } from '@core/services/ai-dictation-run';
import { AiMicDevice } from '@home/components/ai/ai-composer-dictation';

const METER_STEP_MS = 80;

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'tb-ai-mic-menu',
  templateUrl: './ai-mic-menu.component.html',
  standalone: false,
  host: {style: 'display: none'}
})
export class AiMicMenuComponent implements OnDestroy {

  private zone = inject(NgZone);

  readonly deviceId = input<string | null>(null);
  readonly live = input<(() => number) | null>(null);
  readonly picked = output<AiMicDevice>();
  readonly labelled = output<string>();

  readonly menu = viewChild.required(MatMenu);
  private items = viewChildren(MatMenuItem);
  private meter = viewChild<ElementRef<HTMLElement>>('meter');

  readonly dots = Array.from({length: 24});
  readonly noteId = `tb-ai-mic-note-${guid()}`;
  readonly devices = signal<AiMicDevice[]>([]);
  readonly named = signal(true);

  private open = false;
  private session = 0;
  private frame = 0;
  private input: AiMicInput | null = null;
  private readonly onVisibility = () => document.hidden ? this.stopMeter() : this.startMeter();

  ngOnDestroy(): void {
    this.closed();
  }

  isCurrent(device: AiMicDevice): boolean {
    return device.deviceId === (this.deviceId() ?? this.devices()[0]?.deviceId ?? '');
  }

  opened(): void {
    this.open = true;
    document.addEventListener('visibilitychange', this.onVisibility);
    this.loadDevices().then(() => this.startMeter(true));
  }

  closed(): void {
    this.open = false;
    document.removeEventListener('visibilitychange', this.onVisibility);
    this.stopMeter();
  }

  private async loadDevices(): Promise<void> {
    if (!navigator.mediaDevices?.enumerateDevices) {
      this.devices.set([]);
      return;
    }
    try {
      const list = (await navigator.mediaDevices.enumerateDevices()).filter(device => device.kind === 'audioinput');
      this.named.set(list.some(device => !!device.label));
      this.devices.set(list.length ? list.map(device => ({deviceId: device.deviceId, label: device.label})) : [{deviceId: '', label: ''}]);
      const current = list.find(device => device.deviceId === this.deviceId());
      if (current?.label) {
        this.labelled.emit(current.label);
      }
    } catch {
      this.devices.set([{deviceId: '', label: ''}]);
    }
  }

  private async startMeter(focus = false): Promise<void> {
    this.stopMeter();
    const session = this.session;
    await new Promise(resolve => requestAnimationFrame(resolve));
    if (!this.open || session !== this.session) {
      return;
    }
    if (focus) {
      const index = this.devices().findIndex(device => this.isCurrent(device));
      this.items()[Math.max(0, index)]?.focus();
    }
    const meter = this.meter()?.nativeElement;
    if (!meter || !this.named() || document.hidden) {
      return;
    }
    let read = this.live();
    if (!read) {
      try {
        const input = await AiMicInput.open(this.deviceId());
        if (!this.open || session !== this.session) {
          input.close();
          return;
        }
        this.input = input;
        read = () => input.levels().level;
      } catch {
        return;
      }
    }
    const cells = Array.from(meter.children) as HTMLElement[];
    const smooth = aiFollower();
    let at = 0;
    const tick = () => {
      const value = smooth(read());
      const now = performance.now();
      if (now - at >= METER_STEP_MS) {
        at = now;
        const lit = Math.max(1, Math.round(Math.min(1, value * 1.25) * cells.length));
        cells.forEach((cell, i) => cell.classList.toggle('on', i < lit));
      }
      this.frame = requestAnimationFrame(tick);
    };
    this.zone.runOutsideAngular(() => this.frame = requestAnimationFrame(tick));
  }

  private stopMeter(): void {
    this.session++;
    cancelAnimationFrame(this.frame);
    this.input?.close();
    this.input = null;
  }

}
