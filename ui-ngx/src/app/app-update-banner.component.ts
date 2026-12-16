// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { AppUpdateService } from '@core/services/app-update.service';

// The host is the live region and stays in the DOM, so screen readers announce the message when it appears.
@Component({
  selector: 'tb-app-update-banner',
  template: `
    @if (appUpdate.bannerVisible()) {
      <div class="tb-app-update-banner flex items-center gap-2 py-1 pl-4 pr-2">
        <mat-icon class="tb-app-update-banner-icon shrink-0" aria-hidden="true">info</mat-icon>
        <span class="flex-1 text-sm">{{ 'common.new-version-reload-required' | translate }}</span>
        <button mat-button color="primary" type="button" class="shrink-0" (click)="appUpdate.reload()">
          {{ 'action.reload' | translate }}
        </button>
        <button mat-icon-button type="button" class="tb-app-update-banner-close tb-mat-32 shrink-0"
                [attr.aria-label]="'action.close' | translate" (click)="appUpdate.dismissBanner()">
          <mat-icon>close</mat-icon>
        </button>
      </div>
    }
  `,
  styles: `
    .tb-app-update-banner {
      background-color: #fff4e5;
      border-bottom: 1px solid #f0c36d;
      color: rgba(0, 0, 0, 0.87);
    }
    .tb-app-update-banner-icon {
      color: #955400;
    }
    .tb-app-update-banner-close {
      color: rgba(0, 0, 0, 0.6);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    role: 'status',
    class: 'block shrink-0'
  },
  standalone: false
})
export class AppUpdateBannerComponent {
  protected appUpdate = inject(AppUpdateService);
}
