// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, DestroyRef, Inject, OnInit } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { UntypedFormBuilder, UntypedFormGroup, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { Router } from '@angular/router';
import { Store } from '@ngrx/store';
import { finalize } from 'rxjs/operators';
import { AppState } from '@core/core.state';
import { DialogComponent } from '@shared/components/dialog.component';
import { DeviceService } from '@core/http/device.service';
import { DeviceCertificateRevocationService } from '@core/http/device-certificate-revocation.service';
import {
  DeviceCertificateInfo,
  DeviceCertificateRevocation,
  DeviceCertificateRevocationRequest
} from '@shared/models/device-certificate-revocation.models';

export interface RevokeDeviceCertificateDialogData {
  deviceId?: string;
  certificateInfo?: DeviceCertificateInfo;
}

@Component({
  selector: 'tb-revoke-device-certificate-dialog',
  templateUrl: './revoke-device-certificate-dialog.component.html',
  styleUrls: ['./revoke-device-certificate-dialog.component.scss'],
  standalone: false
})
export class RevokeDeviceCertificateDialogComponent extends
  DialogComponent<RevokeDeviceCertificateDialogComponent, DeviceCertificateRevocation> implements OnInit {

  readonly reasonMaxLength = 255;

  revokeFormGroup: UntypedFormGroup;
  certificateInfo: DeviceCertificateInfo;
  revoking = false;

  constructor(protected store: Store<AppState>,
              protected router: Router,
              @Inject(MAT_DIALOG_DATA) public data: RevokeDeviceCertificateDialogData,
              public dialogRef: MatDialogRef<RevokeDeviceCertificateDialogComponent, DeviceCertificateRevocation>,
              private deviceService: DeviceService,
              private revocationService: DeviceCertificateRevocationService,
              private fb: UntypedFormBuilder,
              private destroyRef: DestroyRef) {
    super(store, router, dialogRef);
  }

  ngOnInit(): void {
    this.certificateInfo = this.data?.certificateInfo;
    this.revokeFormGroup = this.fb.group({
      certificate: [null, this.certificateInfo ? [] : [Validators.required, Validators.pattern(/-----BEGIN CERTIFICATE-----/)]],
      certificateFile: [null],
      reason: [null, [Validators.maxLength(this.reasonMaxLength)]]
    });
    this.revokeFormGroup.get('certificateFile').valueChanges.pipe(
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(content => {
      if (content) {
        this.revokeFormGroup.get('certificate').setValue(content);
        this.revokeFormGroup.get('certificate').markAsDirty();
        this.revokeFormGroup.get('certificate').markAsTouched();
      }
    });
  }

  cancel(): void {
    this.dialogRef.close(null);
  }

  revoke(): void {
    if (this.revoking) {
      return;
    }
    this.revoking = true;
    const value = this.revokeFormGroup.value;
    const request: DeviceCertificateRevocationRequest = {
      reason: value.reason?.trim() || null
    };
    if (!this.certificateInfo) {
      request.certificate = value.certificate;
    }
    // Closed only on success, so a rejected request keeps the entered values
    const revocation$ = this.certificateInfo
      ? this.deviceService.revokeDeviceCertificate(this.data.deviceId, request)
      : this.revocationService.revokeCertificate(request);
    revocation$.pipe(
      finalize(() => this.revoking = false)
    ).subscribe(revocation => this.dialogRef.close(revocation));
  }
}
