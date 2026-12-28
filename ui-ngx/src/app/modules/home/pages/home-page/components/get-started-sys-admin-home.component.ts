// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  signal
} from '@angular/core';
import { Store } from '@ngrx/store';
import { TranslateService } from '@ngx-translate/core';
import { AppState } from '@core/core.state';
import { toSignal } from '@angular/core/rxjs-interop';
import { catchError } from 'rxjs/operators';
import { of } from 'rxjs';
import { ActionPreferencesUpdateHomeCards } from '@core/auth/auth.actions';
import { UserSettingsService } from '@core/http/user-settings.service';
import { AdminService } from '@core/http/admin.service';
import { WhiteLabelingService } from '@core/http/white-labeling.service';
import { EntityType } from '@shared/models/entity-type.models';
import { FeaturesInfo } from '@shared/models/settings.models';
import { HomeCardId } from '@shared/models/user-settings.models';
import { HOME_CARDS } from '@home/pages/home-page/home-cards.models';
import { HomeCountService } from '@home/pages/home-page/home-count.service';
import { HomeLoadService } from '@home/pages/home-page/home-load.service';
import { SysAdminHomeService } from '@home/pages/home-page/sys-admin-home.service';

type SysAdminStepKey = 'tenant' | 'email' | 'sms' | 'wl' | '2fa' | 'oauth' | 'slack';

export interface SysAdminStep {
  key: SysAdminStepKey;
  needed: boolean;
  link: string;
  queryParams?: Record<string, string>;
  guide: string;
  feature?: keyof FeaturesInfo;
}

const STEPS: SysAdminStep[] = [
  {key: 'tenant', needed: true, link: '/tenants', queryParams: {action: 'add'}, guide: 'user-guide/multi-tenancy/'},
  {key: 'email', needed: true, link: '/settings/outgoing-mail', guide: 'user-guide/ui/mail-settings/', feature: 'emailEnabled'},
  {key: 'sms', needed: false, link: '/settings/notifications', guide: 'user-guide/ui/sms-provider-settings/', feature: 'smsEnabled'},
  {key: 'wl', needed: false, link: '/white-labeling/whiteLabel', guide: 'user-guide/white-labeling/', feature: 'whiteLabelingEnabled'},
  {key: '2fa', needed: false, link: '/security-settings/2fa', guide: 'user-guide/security/two-factor-authentication/',
    feature: 'twoFaEnabled'},
  {key: 'oauth', needed: false, link: '/security-settings/oauth2', guide: 'user-guide/security/oauth-2-support/', feature: 'oauthEnabled'},
  {key: 'slack', needed: false, link: '/settings/notifications', guide: 'user-guide/ui/slack-settings/', feature: 'notificationEnabled'}
];

interface SysAdminStartRead {
  tenants: number;
  features: FeaturesInfo;
  skipped: string[];
}

export type StepState = 'done' | 'skipped' | 'todo';

export const getStartedSysAdminPlace = (load: HomeLoadService): 'main' | 'side' | 'off' => {
  const last = load.lastRead<SysAdminStartRead>(HomeCardId.GET_STARTED_SYS_ADMIN);
  if (!last || !last.tenants) {
    return 'main';
  }
  const neededLeft = STEPS.some(step => step.needed && step.key !== 'tenant' && !last.features?.[step.feature]);
  return neededLeft ? 'side' : 'off';
};

@Component({
  selector: 'tb-get-started-sys-admin-home',
  templateUrl: './get-started-sys-admin-home.component.html',
  styleUrls: ['./get-started-sys-admin-home.component.scss'],
  standalone: false,
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class GetStartedSysAdminHomeComponent {

  readonly card = HOME_CARDS[HomeCardId.GET_STARTED_SYS_ADMIN];

  readonly total = STEPS.length;

  readonly groups = [
    {label: 'home.get-started-sys-admin.before-tenants', steps: STEPS.filter(step => step.needed)},
    {label: 'home.get-started-sys-admin.when-needed', steps: STEPS.filter(step => !step.needed)}
  ];

  private store = inject(Store<AppState>);
  private translate = inject(TranslateService);
  private userSettingsService = inject(UserSettingsService);
  private readonly docs = inject(WhiteLabelingService).getDocsUrl();

  private readonly tenants = signal<number | null>(null);
  private readonly features = signal<FeaturesInfo | null>(null);
  private readonly skipped = signal<string[] | null>(null);
  private readonly selected = signal<SysAdminStepKey | '-' | null>(null);

  readonly loaded = computed(() => this.tenants() !== null && this.features() !== null && this.skipped() !== null);

  private readonly load = inject(HomeLoadService);
  private readonly fresh = signal({tenants: false, features: false, skipped: false});
  readonly reading = computed(() => !this.failed() && Object.values(this.fresh()).some(value => !value));
  readonly failed = signal(false);
  readonly canSkip = computed(() => this.fresh().skipped);
  readonly readAt = signal<number | null>(null);
  private readonly adminService = inject(AdminService);
  private readonly homeCounts = inject(HomeCountService);

  readonly states = computed<Record<SysAdminStepKey, StepState>>(() => {
    const features = this.features();
    const skipped = this.skipped() ?? [];
    return Object.fromEntries(STEPS.map(step => {
      const done = step.key === 'tenant' ? !!this.tenants() : !!features?.[step.feature];
      let state: StepState = 'todo';
      if (done) {
        state = 'done';
      } else if (!step.needed && skipped.includes(step.key)) {
        state = 'skipped';
      }
      return [step.key, state];
    })) as Record<SysAdminStepKey, StepState>;
  });

  readonly doneCount = computed(() => STEPS.filter(step => this.states()[step.key] === 'done').length);

  readonly progress = computed(() => this.doneCount()
    ? this.translate.instant('home.get-started-sys-admin.progress', {done: this.doneCount(), total: STEPS.length}) : null);

  readonly finished = computed(() => this.loaded() && STEPS.every(step => ['done', 'skipped'].includes(this.states()[step.key])));

  readonly open = computed<SysAdminStep | null>(() => {
    const selected = this.selected();
    if (selected === '-') {
      return null;
    }
    return STEPS.find(step => step.key === selected) ?? STEPS.find(step => this.states()[step.key] === 'todo') ?? null;
  });

  readonly tenantCount = computed(() => this.tenants() ?? 0);

  private readonly license = toSignal(inject(AdminService).getSubscriptionInfo({ignoreErrors: true, ignoreLoading: true})
    .pipe(catchError(() => of(null))), {initialValue: null});

  outOfLicense(step: SysAdminStep): boolean {
    const license = this.license();
    return step.key === 'wl' && !!license && !license.whiteLabelingEnabled && this.state(step) !== 'done';
  }

  licenseWord(): 'grant' | 'development' | 'license' {
    const license = this.license();
    return license?.communityGrantLicense ? 'grant' : license?.development ? 'development' : 'license';
  }

  constructor() {
    const last = this.load.lastRead<SysAdminStartRead>(this.card.id);
    if (last) {
      this.tenants.set(last.tenants);
      this.features.set(last.features);
      this.skipped.set(last.skipped);
      this.readAt.set(this.load.readAt(this.card.id));
    }
    inject(SysAdminHomeService).featuresInfo$.subscribe(features => this.setFeatures(features));
    this.readSkipped();
    this.homeCounts.watchEntityCount(EntityType.TENANT, count => {
      this.tenants.set(count);
      this.markFresh('tenants');
    }, inject(DestroyRef));
  }

  read(): void {
    this.failed.set(false);
    if (!this.fresh().features) {
      this.adminService.getFeaturesInfo({ignoreErrors: true, ignoreLoading: true}).subscribe({
        next: features => this.setFeatures(features),
        error: () => this.failed.set(true)
      });
    }
    if (!this.fresh().skipped) {
      this.readSkipped();
    }
    if (!this.fresh().tenants) {
      this.homeCounts.reread(EntityType.TENANT);
    }
  }

  state(step: SysAdminStep): StepState {
    return this.states()[step.key];
  }

  number(step: SysAdminStep): number {
    return STEPS.indexOf(step) + 1;
  }

  docUrl(step: SysAdminStep): string {
    return this.docs + step.guide;
  }

  toggle(step: SysAdminStep): void {
    this.selected.set(this.open() === step ? '-' : step.key);
  }

  skip(step: SysAdminStep): void {
    const skipped = this.skipped() ?? [];
    const next = skipped.includes(step.key) ? skipped.filter(key => key !== step.key) : [...skipped, step.key];
    this.skipped.set(next);
    this.selected.set(null);
    if (this.loaded()) {
      this.load.keepRead<SysAdminStartRead>(this.card.id, {tenants: this.tenants(), features: this.features(), skipped: next});
    }
    this.userSettingsService.updateGettingStarted({skipped: next}).subscribe();
  }

  private readSkipped(): void {
    this.userSettingsService.getGettingStarted({ignoreErrors: true, ignoreLoading: true}).subscribe({
      next: settings => {
        this.skipped.set(settings?.skipped ?? []);
        this.markFresh('skipped');
      },
      error: () => this.failed.set(true)
    });
  }

  private setFeatures(features: FeaturesInfo | null): void {
    if (!features) {
      this.failed.set(true);
      return;
    }
    this.features.set(features);
    this.markFresh('features');
  }

  private markFresh(part: 'tenants' | 'features' | 'skipped'): void {
    this.fresh.set({...this.fresh(), [part]: true});
    if (Object.values(this.fresh()).every(value => value)) {
      this.load.keepRead<SysAdminStartRead>(this.card.id, {tenants: this.tenants(), features: this.features(), skipped: this.skipped()});
      this.readAt.set(Date.now());
    }
  }

  close(): void {
    this.store.dispatch(new ActionPreferencesUpdateHomeCards({[HomeCardId.GET_STARTED_SYS_ADMIN]: false}));
  }
}
