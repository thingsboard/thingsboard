// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { SignupRequestValues, SignUpResult } from '@shared/models/signup.models';
import { defaultHttpOptionsFromConfig, RequestConfig } from '@core/http/http-utils';
import { Observable } from 'rxjs';
import { LoginResponse } from '@shared/models/login.models';

@Injectable({
  providedIn: 'root'
})
export class SignupService {

  constructor(
    private http: HttpClient
  ) {
  }

  public signup(signupRequest: SignupRequestValues, config?: RequestConfig): Observable<SignUpResult> {
    return this.http.post<SignUpResult>('/api/noauth/signup', signupRequest, defaultHttpOptionsFromConfig(config));
  }

  public acceptPrivacyPolicy(config?: RequestConfig): Observable<LoginResponse> {
    return this.http.post<LoginResponse>('/api/signup/acceptPrivacyPolicy', null, defaultHttpOptionsFromConfig(config));
  }

  public deleteTenantAccount(config?: RequestConfig): Observable<any> {
    return this.http.delete('/api/signup/tenantAccount', defaultHttpOptionsFromConfig(config));
  }

}
