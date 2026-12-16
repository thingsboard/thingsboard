// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, OnInit } from '@angular/core';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { PageComponent } from '@shared/components/page.component';
import { UntypedFormBuilder, UntypedFormGroup } from '@angular/forms';
import { IpAllowlistCallerInfo, IpAllowlistSettings, IpAllowlistSettingsInfo } from '@shared/models/settings.models';
import { AdminService } from '@core/http/admin.service';
import { HasConfirmForm } from '@core/guards/confirm-on-exit.guard';
import { DialogService } from '@core/services/dialog.service';
import { TranslateService } from '@ngx-translate/core';
import { HttpErrorResponse } from '@angular/common/http';
import { parseHttpErrorMessage } from '@core/utils';
import { isIpInAllowlist, isValidIpOrCidr } from '@core/ip-address.utils';
import { ActionNotificationShow } from '@core/notification/notification.actions';
import { Constants } from '@shared/models/constants';
import { forkJoin, of } from 'rxjs';
import { catchError } from 'rxjs/operators';

@Component({
    selector: 'tb-ip-allowlist-settings',
    templateUrl: './ip-allowlist-settings.component.html',
    styleUrls: ['./settings-card.scss', './ip-allowlist-settings.component.scss'],
    standalone: false
})
export class IpAllowlistSettingsComponent extends PageComponent implements OnInit, HasConfirmForm {

  ipAllowlistFormGroup: UntypedFormGroup;

  showMainLoadingBar = false;

  readonly isValidIpOrCidr = isValidIpOrCidr;

  callerInfo: IpAllowlistCallerInfo = null;

  settingsLoaded = false;

  private ipAllowlistSettings: IpAllowlistSettingsInfo;

  constructor(protected store: Store<AppState>,
              private adminService: AdminService,
              private dialogService: DialogService,
              private translate: TranslateService,
              private fb: UntypedFormBuilder) {
    super(store);
    this.ipAllowlistFormGroup = this.fb.group({
      ipAllowlist: [null]
    });
  }

  ngOnInit(): void {
    forkJoin([
      this.adminService.getIpAllowlistSettings(),
      this.adminService.getIpAllowlistCallerInfo({ignoreLoading: true, ignoreErrors: true}).pipe(catchError(() => of(null)))
    ]).subscribe(([settings, callerInfo]) => {
      this.callerInfo = callerInfo;
      this.processIpAllowlistSettings(settings);
      this.settingsLoaded = true;
    });
  }

  get callerIp(): string {
    return this.callerInfo?.ip;
  }

  get currentAllowlist(): string[] {
    return this.ipAllowlistFormGroup.get('ipAllowlist').value;
  }

  // mirrors the backend: a provisioned-only list restricts access on its own
  get isRestricted(): boolean {
    return !!this.currentAllowlist?.length || !!this.provisionedIpAllowlist.length;
  }

  get provisionedIpAllowlist(): string[] {
    return this.ipAllowlistSettings?.provisionedIpAllowlist ?? [];
  }

  get allowedNetworksCount(): number {
    return new Set([...(this.currentAllowlist ?? []), ...this.provisionedIpAllowlist]).size;
  }

  get showCallerIpHint(): boolean {
    return !!this.callerIp
      && !this.callerInfo.behindUntrustedProxy
      && !this.callerInfo.alwaysAllowed
      && !isIpInAllowlist(this.callerIp, this.currentAllowlist ?? [])
      && !isIpInAllowlist(this.callerIp, this.provisionedIpAllowlist);
  }

  addCallerIp(): void {
    const control = this.ipAllowlistFormGroup.get('ipAllowlist');
    const current: string[] = control.value || [];
    if (!current.includes(this.callerIp)) {
      control.setValue([...current, this.callerIp]);
      control.markAsDirty();
    }
  }

  save(): void {
    const settings: IpAllowlistSettings = {ipAllowlist: this.ipAllowlistFormGroup.value.ipAllowlist};
    this.saveSettings(settings, false);
  }

  discardSetting() {
    this.resetForm();
  }

  confirmForm(): UntypedFormGroup {
    return this.ipAllowlistFormGroup;
  }

  private saveSettings(settings: IpAllowlistSettings, force: boolean) {
    this.adminService.saveIpAllowlistSettings(settings, force, {ignoreErrors: true}).subscribe({
      next: saved => this.processIpAllowlistSettings(saved),
      error: (error: HttpErrorResponse) => this.handleSaveError(settings, error)
    });
  }

  private handleSaveError(settings: IpAllowlistSettings, error: HttpErrorResponse) {
    const message = parseHttpErrorMessage(error, this.translate).message;
    if (error.error?.errorCode === Constants.serverErrorCode.ipAllowlistLockout) {
      this.dialogService.confirm(
        this.translate.instant('admin.ip-allowlist.lockout-title'),
        message,
        this.translate.instant('action.cancel'),
        this.translate.instant('admin.ip-allowlist.save-anyway')
      ).subscribe(confirmed => {
        if (confirmed) {
          this.saveSettings(settings, true);
        }
      });
    } else {
      this.store.dispatch(new ActionNotificationShow({message, type: 'error'}));
    }
  }

  private processIpAllowlistSettings(settings: IpAllowlistSettingsInfo) {
    this.ipAllowlistSettings = settings;
    this.resetForm();
  }

  private resetForm() {
    this.ipAllowlistFormGroup.reset({ipAllowlist: this.ipAllowlistSettings?.ipAllowlist ?? []});
  }
}
