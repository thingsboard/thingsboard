// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, NgZone, OnDestroy, signal } from '@angular/core';
import { TelemetryWebsocketService } from '@core/ws/telemetry-websocket.service';
import { TelemetrySubscriber } from '@shared/models/telemetry/telemetry.models';
import { aiCreditsResetDate, watchAiCredits } from '@home/components/ai/ai-credits.models';
import { ApiUsageStateValue } from '@shared/models/api-usage.models';
import { ShortNumberPipe } from '@shared/pipe/short-number.pipe';

@Component({
  selector: 'tb-ai-credits',
  templateUrl: './ai-credits.component.html',
  styleUrls: ['./ai-credits.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: false,
})
export class AiCreditsComponent implements OnDestroy {

  active = input<boolean>(true);

  aiCreditsCount = signal(0);
  aiCreditsLimit = signal(0);
  aiApiState = signal<string>(null);

  hasData = computed(() => this.aiCreditsLimit() > 0);

  usagePercent = computed(() => {
    const max = this.aiCreditsLimit();
    return max > 0 ? Math.min((this.aiCreditsCount() / max) * 100, 100) : 0;
  });

  status = computed(() => this.aiApiState() ?? ApiUsageStateValue.ENABLED);

  over = computed(() => this.status() === ApiUsageStateValue.DISABLED || this.usagePercent() >= 100);

  near = computed(() => !this.over() && (this.status() === ApiUsageStateValue.WARNING || this.usagePercent() >= 80));

  arcDash = computed(() => {
    const circumference = 2 * Math.PI * 8;
    const share = Math.max(this.usagePercent() / 100, this.aiCreditsCount() > 0 ? 0.02 : 0);
    return `${(share * circumference).toFixed(2)} ${circumference.toFixed(2)}`;
  });

  private shortNumber = inject(ShortNumberPipe);

  usedLabel = computed(() => this.shortNumber.transform(this.aiCreditsCount(), {roundDown: true}));
  maxLabel = computed(() => this.shortNumber.transform(this.aiCreditsLimit()));
  left = computed(() => Math.max(0, this.aiCreditsLimit() - this.aiCreditsCount()));
  leftLabel = computed(() => this.shortNumber.transform(this.left(), {roundDown: true}));

  resetDate = computed(() => aiCreditsResetDate());

  private telemetryWsService = inject(TelemetryWebsocketService);
  private zone = inject(NgZone);

  private telemetrySubscriber: TelemetrySubscriber;

  private activeEffect = effect(() => {
    if (this.active()) {
      this.subscribeToCredits();
    } else {
      this.unsubscribeFromCredits();
    }
  });

  ngOnDestroy(): void {
    this.unsubscribeFromCredits();
  }

  private unsubscribeFromCredits(): void {
    if (this.telemetrySubscriber) {
      this.telemetrySubscriber.unsubscribe();
      this.telemetrySubscriber = null;
    }
  }

  private subscribeToCredits(): void {
    if (this.telemetrySubscriber) {
      return;
    }
    this.telemetrySubscriber = watchAiCredits(this.telemetryWsService, this.zone, update => {
      if (update.count !== undefined) {
        this.aiCreditsCount.set(update.count);
      }
      if (update.limit !== undefined) {
        this.aiCreditsLimit.set(update.limit);
      }
      if (update.state) {
        this.aiApiState.set(update.state);
      }
    });
  }
}
