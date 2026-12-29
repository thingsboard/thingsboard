// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, HostBinding, ViewChild } from '@angular/core';
import { AuthService } from '@core/auth/auth.service';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { FormBuilder } from '@angular/forms';
import { SignupRequest, SignupRequestValues, SignUpResult } from '@shared/models/signup.models';
import { ActivatedRoute, Router } from '@angular/router';
import { ActionNotificationShow } from '@core/notification/notification.actions';
import { TranslateService } from '@ngx-translate/core';
import { SignupService } from '@core/http/signup.service';
import { DialogService } from '@core/services/dialog.service';
import { ReCaptcha2Component, ReCaptchaV3Service } from 'ngx-captcha';
import { SelfRegistrationService } from '@core/http/self-register.service';
import { WhiteLabelingService } from '@core/http/white-labeling.service';
import { MatDialog } from '@angular/material/dialog';
import { SignupDialogComponent, SignupDialogData } from '@modules/signup/pages/signup/signup-dialog.component';
import { from } from 'rxjs';
import { UserPasswordPolicy } from '@shared/models/settings.models';
import { passwordStrengthValidator } from '@shared/models/password.models';
import { LegalDocumentsService } from '@core/http/legal-documents.service';
import {
  LegalDocumentInfo,
  LegalDocumentsInfo,
  legalDocumentTitleTranslations,
  PRIVACY_POLICY,
  TERMS_OF_USE
} from '@shared/models/legal-documents.models';
import {
  LegalDocumentDialogComponent,
  LegalDocumentDialogData
} from '@shared/components/legal/legal-document-dialog.component';
import { map } from 'rxjs/operators';
import { HttpErrorResponse } from '@angular/common/http';

@Component({
    selector: 'tb-signup',
    templateUrl: './signup.component.html',
    styleUrls: ['./signup.component.scss'],
    standalone: false
})
export class SignupComponent {

  @ViewChild('recaptcha') recaptchaComponent: ReCaptcha2Component;

  private signupRequest = SignupRequest.create();

  signup = this.fb.group({
    fields: this.signupRequest.fields,
    recaptchaResponse: [this.signupRequest.recaptchaResponse]
  })
  acceptPrivacyPolicy: boolean;
  acceptTermsOfUse: boolean;
  acceptAll: boolean;
  signupParams = this.selfRegistrationService.signUpParams;
  passwordPolicy: UserPasswordPolicy;
  legalDocuments: LegalDocumentInfo[] = [];
  acceptedLegalDocuments: {[key: string]: boolean} = {};

  isLoading = false;

  @HostBinding('class') class = 'tb-custom-css';

  constructor(private store: Store<AppState>,
              private route: ActivatedRoute,
              private router: Router,
              private authService: AuthService,
              private signupService: SignupService,
              public wl: WhiteLabelingService,
              private selfRegistrationService: SelfRegistrationService,
              private dialogService: DialogService,
              private translate: TranslateService,
              private reCaptchaV3Service: ReCaptchaV3Service,
              private dialog: MatDialog,
              private legalDocumentsService: LegalDocumentsService,
              private fb: FormBuilder) {
    this.passwordPolicy = this.route.snapshot.data['passwordPolicy'];
    this.setLegalDocuments(this.route.snapshot.data['legalDocuments']);
    this.signup.get('fields.PASSWORD').setValidators(passwordStrengthValidator(this.passwordPolicy));
  }

  signUp(): void {
    if (this.signup.valid) {
      if (this.validateSignUpRequest()) {
        const signupRequestValue = this.signup.value;
        delete signupRequestValue.fields.CHECK_PASSWORD;
        if (this.signupParams?.captcha?.version === 'v2') {
          this.executeSignup(signupRequestValue as SignupRequestValues);
        } else {
          from(this.reCaptchaV3Service.executeAsPromise(this.signupParams?.captcha?.siteKey,
            this.signupParams?.captcha?.logActionName, {useGlobalDomain: true})).subscribe(
            {
              next: (token) => {
                signupRequestValue.recaptchaResponse = token;
                this.executeSignup(signupRequestValue as SignupRequestValues);
              },
              error: err => {
                this.store.dispatch(new ActionNotificationShow({ message: 'ReCaptcha error: ' + err,
                  type: 'error' }));
              }
            }
          );
        }
      }
    } else {
      this.signup.markAllAsTouched();
    }
  }

  get showLegacyPrivacyPolicy(): boolean {
    return this.signupParams.showPrivacyPolicy && !this.hasLegalDocument(PRIVACY_POLICY);
  }

  get showLegacyTermsOfUse(): boolean {
    return this.signupParams.showTermsOfUse && !this.hasLegalDocument(TERMS_OF_USE);
  }

  legalDocumentTitle(document: LegalDocumentInfo): string {
    return document.title ?? this.translate.instant(legalDocumentTitleTranslations.get(document.key));
  }

  openLegalDocument($event: Event, document: LegalDocumentInfo) {
    $event.stopPropagation();
    $event.preventDefault();
    this.dialog.open<LegalDocumentDialogComponent, LegalDocumentDialogData, boolean>(LegalDocumentDialogComponent, {
      disableClose: false,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data: {
        title: this.legalDocumentTitle(document),
        text$: this.legalDocumentsService.getSignUpLegalDocument(document.key).pipe(map(info => info.text)),
        acceptable: true
      }
    }).afterClosed().subscribe(accepted => {
      if (accepted) {
        this.acceptedLegalDocuments[document.key] = true;
      }
    });
  }

  private hasLegalDocument(key: string): boolean {
    return this.legalDocuments.some(document => document.key === key);
  }

  private setLegalDocuments(info: LegalDocumentsInfo) {
    this.legalDocuments = info?.active ? info.documents ?? [] : [];
    this.acceptedLegalDocuments = {};
  }

  private reloadLegalDocuments() {
    this.legalDocumentsService.getSignUpLegalDocuments({ignoreErrors: true}).subscribe(
      info => this.setLegalDocuments(info)
    );
  }

  private executeSignup(signupRequest: SignupRequestValues): void {
    this.isLoading = true;
    if (this.legalDocuments.length) {
      signupRequest.acceptedLegalDocuments = this.legalDocuments.map(document =>
        ({key: document.key, revision: document.revision, hash: document.hash}));
    }
    this.signupService.signup(signupRequest).subscribe({
      next: (signupResult) => {
        if (signupResult === SignUpResult.INACTIVE_USER_EXISTS) {
          this.isLoading = false;
          this.promptToResendEmailVerification();
          if (this.recaptchaComponent) {
            this.recaptchaComponent.resetCaptcha();
          }
        } else {
          this.router.navigateByUrl(`/signup/emailVerification?email=${this.emailToURLParam}`).then(() => {});
        }
      },
      error: (error: HttpErrorResponse) => {
        this.isLoading = false;
        if (this.recaptchaComponent) {
          this.recaptchaComponent.resetCaptcha();
        }
        if (error?.status === 409) {
          this.reloadLegalDocuments();
        }
      }
    });
  }

  private promptToResendEmailVerification() {
    this.dialogService.confirm(
      this.translate.instant('signup.inactive-user-exists-title'),
      this.translate.instant('signup.inactive-user-exists-text'),
      this.translate.instant('action.cancel'),
      this.translate.instant('signup.resend')
    ).subscribe((result) => {
      if (result) {
        this.authService.resendEmailActivation(this.signup.get('fields.EMAIL').value).subscribe(
          () => {
            this.router.navigateByUrl(`/signup/emailVerification?email=${this.emailToURLParam}`).then(() => {});
          }
        );
      }
    });
  }

  private validateSignUpRequest(): boolean {
    if (this.signupParams?.captcha?.version === 'v2' &&
      (!this.signup.get('recaptchaResponse').value || this.signup.get('recaptchaResponse').value.length < 1)) {
      this.store.dispatch(new ActionNotificationShow({ message: this.translate.instant('signup.no-captcha-message'),
        type: 'error' }));
      return false;
    }
    if (this.legalDocuments.some(document => !this.acceptedLegalDocuments[document.key])) {
      this.store.dispatch(new ActionNotificationShow({
        message: this.translate.instant('legal-documents.accept-all-message'),
        type: 'error'
      }));
      return false;
    }
    if (this.showLegacyPrivacyPolicy && this.showLegacyTermsOfUse) {
      if (!this.acceptAll) {
        this.store.dispatch(new ActionNotificationShow({
          message: this.translate.instant('signup.accept-privacy-policy-and-terms-of-use-message'),
          type: 'error'
        }));
        return false;
      }
    } else if (this.showLegacyPrivacyPolicy) {
      if (!this.acceptPrivacyPolicy) {
        this.store.dispatch(new ActionNotificationShow({
          message: this.translate.instant('signup.accept-privacy-policy-message'),
          type: 'error'
        }));
        return false;
      }
    } else if (this.showLegacyTermsOfUse) {
      if (!this.acceptTermsOfUse) {
        this.store.dispatch(new ActionNotificationShow({
          message: this.translate.instant('signup.accept-terms-of-use-message'),
          type: 'error'
        }));
        return false;
      }
    }
    return true;
  }

  openPrivacyPolicy($event: Event) {
    if ($event) {
      $event.stopPropagation();
      $event.preventDefault();
    }
    this.dialog.open<SignupDialogComponent, SignupDialogData, boolean>
    (SignupDialogComponent, {
      disableClose: false,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data: {
        title: 'signup.privacy-policy',
        content$: this.selfRegistrationService.loadPrivacyPolicy()
      }
    }).afterClosed()
      .subscribe((res) => {
        if (res) {
          this.acceptPrivacyPolicy = true;
          if (this.showLegacyTermsOfUse && this.acceptTermsOfUse) {
            this.acceptAll = true;
          }
        }
      });
  }

  openTermsOfUse($event: Event) {
    if ($event) {
      $event.stopPropagation();
      $event.preventDefault();
    }
    this.dialog.open<SignupDialogComponent, SignupDialogData, boolean>
    (SignupDialogComponent, {
      disableClose: false,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data: {
        title: 'signup.terms-of-use',
        content$: this.selfRegistrationService.loadTermsOfUse()
      }
    }).afterClosed()
      .subscribe((res) => {
        if (res) {
          this.acceptTermsOfUse = true;
          if (this.showLegacyPrivacyPolicy && this.acceptPrivacyPolicy) {
            this.acceptAll = true;
          }
        }
      });
  }

  private get emailToURLParam(): string {
    return encodeURIComponent(this.signup.get('fields.EMAIL').value);
  }
}
