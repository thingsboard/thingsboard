// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  ElementRef,
  inject,
  Injector,
  signal,
  untracked
} from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { map } from 'rxjs/operators';
import { ClipboardService } from 'ngx-clipboard';
import { UserSettingsService } from '@core/http/user-settings.service';
import { WhiteLabelingService } from '@core/http/white-labeling.service';
import { ToastNotificationService } from '@core/services/toast-notification.service';
import { baseUrl } from '@core/utils';
import { GettingStarted, HomeCardId } from '@shared/models/user-settings.models';
import { HOME_CARDS } from '@home/pages/home-page/home-cards.models';
import { homeToast } from '@home/pages/home-page/home-list.models';
import { HomeLoadService } from '@home/pages/home-page/home-load.service';
import { decorateCodeBlocks } from '@home/components/ai/ai-code-block';

export interface GetStartedStep {
  key: string;
  doc: string;
  link?: string;
  page?: string;
  code?: string;
}

const sendCommand = (temperature: number): string =>
  `curl -X POST ${baseUrl()}/api/v1/$ACCESS_TOKEN/telemetry \\\n  -H "Content-Type: application/json" \\\n  -d '{"temperature": ${temperature}}'`;

@Component({
  selector: 'tb-get-started-home',
  templateUrl: './get-started-home.component.html',
  styleUrls: ['./get-started-home.component.scss'],
  standalone: false,
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class GetStartedHomeComponent {

  readonly card = HOME_CARDS[HomeCardId.GET_STARTED];

  private userSettingsService = inject(UserSettingsService);
  private translate = inject(TranslateService);
  private clipboard = inject(ClipboardService);
  private toast = inject(ToastNotificationService);
  private host = inject<ElementRef<HTMLElement>>(ElementRef);
  private injector = inject(Injector);

  private readonly docs = inject(WhiteLabelingService).getDocsUrl();

  readonly steps: GetStartedStep[] = [
    {key: 'add-device', doc: 'getting-started/1/#step-11-create-a-device', link: '/entities/devices/all', page: 'device.devices'},
    {key: 'send-value', doc: 'getting-started/1/#step-12-verify-device-connectivity', code: sendCommand(25)},
    {key: 'add-dashboard', doc: 'getting-started/2/', link: '/dashboards/all', page: 'dashboard.dashboards'},
    {key: 'add-alarm-rule', doc: 'getting-started/3/#step-31-configure-alarm-rule', link: '/alarms/alarm-rules',
      page: 'home.get-started.alarm-rules'},
    {key: 'raise-alarm', doc: 'getting-started/3/#step-32-trigger-an-alarm', code: sendCommand(26)},
    {key: 'share', doc: 'getting-started/4/#step-41-create-a-customer', link: '/customers/all', page: 'customer.customers'}
  ];

  private readonly settings = signal<GettingStarted | null>(null);

  readonly loaded = computed(() => this.settings() !== null);

  readonly state = inject(HomeLoadService).reader<GettingStarted>(this.card.id,
    () => this.userSettingsService.getGettingStarted({ignoreLoading: true, ignoreErrors: true}).pipe(
      map(settings => ({lastSelectedIndex: settings?.lastSelectedIndex ?? 0, maxSelectedIndex: settings?.maxSelectedIndex ?? 0,
        ...(settings?.done ? {done: settings.done} : {})}))
    ),
    settings => this.settings.set(settings));
  readonly known = computed(() => !!this.state.last || this.state.fresh());
  readonly footText = computed(() => this.state.failed() && !this.known() ? this.translate.instant('home.load.progress-failed') : null);

  private readonly doneKeys = computed<ReadonlySet<string>>(() => {
    const settings = this.settings();
    if (settings?.done) {
      return new Set(settings.done);
    }
    const count = Math.min(this.steps.length, Math.max(0, settings?.maxSelectedIndex ?? 0));
    return new Set(this.steps.slice(0, count).map(step => step.key));
  });

  readonly done = computed(() => this.steps.filter(step => this.doneKeys().has(step.key)).length);

  readonly allDone = computed(() => this.done() >= this.steps.length);

  private readonly firstOpen = computed(() => {
    const index = this.steps.findIndex(step => !this.doneKeys().has(step.key));
    return index < 0 ? this.steps.length : index;
  });

  readonly open = computed(() => {
    if (this.allDone()) {
      return -1;
    }
    const last = this.settings()?.lastSelectedIndex;
    return last != null && last >= 0 && last < this.steps.length ? last : this.firstOpen();
  });

  readonly progress = computed(() => {
    if (!this.known() || !this.done()) {
      return null;
    }
    return this.allDone()
      ? this.translate.instant('home.get-started.all-done')
      : this.translate.instant('home.get-started.progress', {done: this.done(), total: this.steps.length});
  });

  constructor() {
    this.settings.set({lastSelectedIndex: 0, maxSelectedIndex: 0, done: []});
    this.state.start();
    effect(() => {
      this.open();
      untracked(() => afterNextRender(() => decorateCodeBlocks(this.host.nativeElement, this.translate,
        text => this.clipboard.copyFromContent(text)), {injector: this.injector}));
    });
  }

  docUrl(step: GetStartedStep): string {
    return this.docs + step.doc;
  }

  isDone(index: number): boolean {
    return this.doneKeys().has(this.steps[index].key);
  }

  select(index: number): void {
    if (index === this.open()) {
      return;
    }
    if (this.state.fresh()) {
      this.save({...this.settings(), lastSelectedIndex: index});
    } else {
      this.settings.set({...this.settings(), lastSelectedIndex: index});
    }
  }

  toggle(index: number): void {
    const key = this.steps[index].key;
    const ticking = !this.isDone(index);
    const done = this.steps.map(step => step.key).filter(stepKey => stepKey === key ? ticking : this.doneKeys().has(stepKey));
    const leading = this.steps.findIndex(step => !done.includes(step.key));
    const next = ticking ? this.steps.findIndex((step, i) => i > index && !done.includes(step.key)) : index;
    this.save({
      lastSelectedIndex: next < 0 ? Math.max(0, leading) : next,
      maxSelectedIndex: leading < 0 ? this.steps.length : leading,
      done
    });
  }

  startOver(): void {
    const before = this.settings();
    this.save({lastSelectedIndex: 0, maxSelectedIndex: 0, done: []});
    this.toast.dispatchNotification(homeToast(this.translate.instant('home.get-started.started-over'), {
      label: this.translate.instant('home.customize.undo'),
      action: () => this.save(before)
    }));
  }

  private save(settings: GettingStarted): void {
    this.settings.set(settings);
    this.state.keep(settings);
    this.userSettingsService.updateGettingStarted(settings, {ignoreLoading: true}).subscribe();
  }
}
