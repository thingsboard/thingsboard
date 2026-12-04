// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, Component, computed, DestroyRef, inject, input, signal, WritableSignal } from '@angular/core';
import { EntityType } from '@shared/models/entity-type.models';
import { FeaturesInfo } from '@shared/models/settings.models';
import { HomeCardId } from '@shared/models/user-settings.models';
import { HOME_CARDS } from '@home/pages/home-page/home-cards.models';
import { HomeCountService } from '@home/pages/home-page/home-count.service';
import { SysAdminHomeService } from '@home/pages/home-page/sys-admin-home.service';
import { AdminService } from '@core/http/admin.service';

interface InstallCount {
  label: string;
  entityType: EntityType;
  link?: string;
  count: WritableSignal<number | null>;
}

interface InstallFeature {
  label: string;
  key: keyof FeaturesInfo;
  link: string;
}

const FEATURES: InstallFeature[] = [
  {label: 'home.install.white-labeling', key: 'whiteLabelingEnabled', link: '/white-labeling/whiteLabel'},
  {label: 'home.install.mail-server', key: 'emailEnabled', link: '/settings/outgoing-mail'},
  {label: 'home.install.sms-provider', key: 'smsEnabled', link: '/settings/notifications'},
  {label: 'home.install.slack', key: 'notificationEnabled', link: '/settings/notifications'},
  {label: 'home.install.oauth', key: 'oauthEnabled', link: '/security-settings/oauth2'},
  {label: 'home.install.two-fa', key: 'twoFaEnabled', link: '/security-settings/2fa'}
];

@Component({
  selector: 'tb-install-items-home',
  templateUrl: './install-items-home.component.html',
  styleUrls: ['./install-items-home.component.scss'],
  standalone: false,
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class InstallItemsHomeComponent {

  withFeatures = input(true);

  readonly card = HOME_CARDS[HomeCardId.INSTALL_ITEMS];

  readonly counts: InstallCount[] = [
    {label: 'home.install.tenants', entityType: EntityType.TENANT, link: '/tenants', count: signal(null)},
    {label: 'home.install.tenant-profiles', entityType: EntityType.TENANT_PROFILE, link: '/tenantProfiles', count: signal(null)},
    {label: 'home.install.users', entityType: EntityType.USER, count: signal(null)},
    {label: 'home.install.customers', entityType: EntityType.CUSTOMER, count: signal(null)},
    {label: 'home.install.dashboards', entityType: EntityType.DASHBOARD, count: signal(null)},
    {label: 'home.install.integrations', entityType: EntityType.INTEGRATION, count: signal(null)}
  ];

  private readonly featuresInfo = signal<FeaturesInfo | null>(null);

  readonly features = computed(() => {
    const info = this.featuresInfo();
    return FEATURES.map(feature => ({...feature, on: info ? !!info[feature.key] : null}));
  });

  readonly loaded = computed(() => !!this.featuresInfo());

  readonly configured = computed(() => this.features().filter(feature => feature.on).length);

  readonly ready = computed(() => this.counts.every(item => item.count() !== null) && (!this.withFeatures() || this.loaded()));

  private readonly adminService = inject(AdminService);
  private readonly homeCounts = inject(HomeCountService);
  private readonly destroyRef = inject(DestroyRef);
  private releases: (() => void)[] = [];

  constructor() {
    inject(SysAdminHomeService).featuresInfo$.subscribe(info => this.featuresInfo.set(info));
    this.watchCounts();
  }

  retry(): void {
    if (!this.loaded()) {
      this.adminService.getFeaturesInfo({ignoreErrors: true, ignoreLoading: true}).subscribe({
        next: info => this.featuresInfo.set(info),
        error: () => {}
      });
    }
    this.releases.forEach(release => release());
    this.watchCounts();
  }

  private watchCounts(): void {
    this.releases = this.counts.map(item =>
      this.homeCounts.watchEntityCount(item.entityType, count => item.count.set(count), this.destroyRef));
  }
}
