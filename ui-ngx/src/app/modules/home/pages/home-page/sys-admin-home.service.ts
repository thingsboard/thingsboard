// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { inject, Injectable, signal } from '@angular/core';
import { Observable, of } from 'rxjs';
import { catchError, shareReplay, startWith, tap } from 'rxjs/operators';
import { AdminService } from '@core/http/admin.service';
import { FeaturesInfo, UpdateMessage } from '@shared/models/settings.models';
import { HomeCardId } from '@shared/models/user-settings.models';
import { HomeLoadService } from '@home/pages/home-page/home-load.service';
import { environment as env } from '@env/environment';

let hiddenRelease: string | null = null;

const releaseOf = (version: string | null | undefined): string => (version ?? '').match(/^\d+(\.\d+)*/)?.[0] ?? '';

@Injectable()
export class SysAdminHomeService {

  private adminService = inject(AdminService);

  readonly featuresInfo$: Observable<FeaturesInfo | null> = this.adminService.getFeaturesInfo({ignoreErrors: true, ignoreLoading: true}).pipe(
    catchError(() => of(null)),
    shareReplay(1)
  );

  private load = inject(HomeLoadService);

  private lastUpdate = this.keptUpdate();

  readonly update$: Observable<UpdateMessage | null> = this.adminService.checkUpdates({ignoreErrors: true, ignoreLoading: true}).pipe(
    tap(update => this.load.keepRead(HomeCardId.PRODUCT_RELEASE, update)),
    catchError(() => of(this.lastUpdate)),
    startWith(this.lastUpdate),
    shareReplay(1)
  );

  readonly hiddenRelease = signal<string | null>(hiddenRelease);

  private keptUpdate(): UpdateMessage | null {
    const kept = this.load.lastRead<UpdateMessage>(HomeCardId.PRODUCT_RELEASE);
    return kept && releaseOf(kept.currentVersion) === releaseOf(env.tbVersion) ? kept : null;
  }

  setHiddenRelease(version: string | null): void {
    hiddenRelease = version;
    this.hiddenRelease.set(version);
  }
}
