// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { inject, NgModule } from '@angular/core';
import { ResolveFn, RouterModule, Routes } from '@angular/router';

import { AuthGuard } from '@core/guards/auth.guard';
import { SignupComponent } from '@modules/signup/pages/signup/signup.component';
import { EmailVerificationComponent } from '@modules/signup/pages/signup/email-verification.component';
import { EmailVerifiedComponent } from '@modules/signup/pages/signup/email-verified.component';
import { TbRecaptchaComponent } from '@modules/signup/pages/signup/tb-recaptcha.component';
import { passwordPolicyResolver } from '@modules/login/login-routing.module';
import { LegalDocumentsService } from '@core/http/legal-documents.service';
import { LegalDocumentsInfo } from '@shared/models/legal-documents.models';
import { of } from 'rxjs';
import { catchError } from 'rxjs/operators';

export const signUpLegalDocumentsResolver: ResolveFn<LegalDocumentsInfo> = () =>
  inject(LegalDocumentsService).getSignUpLegalDocuments({ignoreErrors: true}).pipe(
    catchError(() => of({active: false, documents: []}))
  );

const routes: Routes = [
  {
    path: 'signup',
    component: SignupComponent,
    data: {
      title: 'signup.signup',
      module: 'public'
    },
    canActivate: [AuthGuard],
    resolve: {
      passwordPolicy: passwordPolicyResolver,
      legalDocuments: signUpLegalDocumentsResolver
    }
  },
  {
    path: 'signup/emailVerification',
    component: EmailVerificationComponent,
    data: {
      title: 'signup.email-verification',
      module: 'public'
    },
    canActivate: [AuthGuard]
  },
  {
    path: 'signup/emailVerified',
    component: EmailVerifiedComponent,
    data: {
      title: 'signup.account-activation-title',
      module: 'public'
    },
    canActivate: [AuthGuard]
  },
  {
    path: 'signup/recaptcha',
    component: TbRecaptchaComponent,
    data: {
      title: 'signup.recaptcha-title',
      module: 'public'
    },
    canActivate: [AuthGuard]
  }
];

@NgModule({
  imports: [RouterModule.forChild(routes)],
  exports: [RouterModule]
})
export class SignupRoutingModule { }
