// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { defaultHttpOptions, defaultHttpOptionsFromConfig, RequestConfig } from '@core/http/http-utils';
import {
  AcceptedLegalDocument,
  LegalDocumentInfo,
  LegalDocumentsConfig,
  LegalDocumentsInfo,
  LegalDocumentsUpdateRequest,
  SignUpLegalDocumentsConfig,
  SignUpLegalDocumentUpdate
} from '@shared/models/legal-documents.models';
import { LoginResponse } from '@shared/models/login.models';

@Injectable({
  providedIn: 'root'
})
export class LegalDocumentsService {

  constructor(private http: HttpClient) {
  }

  public getLegalDocumentsConfig(customerId?: string, config?: RequestConfig): Observable<LegalDocumentsConfig> {
    return this.http.get<LegalDocumentsConfig>(`/api/whiteLabel/legalDocuments${this.customerParam(customerId)}`,
      defaultHttpOptionsFromConfig(config));
  }

  public saveLegalDocumentsConfig(request: LegalDocumentsUpdateRequest, customerId?: string,
                                  config?: RequestConfig): Observable<LegalDocumentsConfig> {
    return this.http.post<LegalDocumentsConfig>(`/api/whiteLabel/legalDocuments${this.customerParam(customerId)}`, request,
      defaultHttpOptionsFromConfig(config));
  }

  public getInheritedLegalDocument(key: string, customerId?: string, config?: RequestConfig): Observable<LegalDocumentInfo> {
    return this.http.get<LegalDocumentInfo>(`/api/whiteLabel/legalDocuments/inherited/${key}${this.customerParam(customerId)}`,
      defaultHttpOptionsFromConfig(config));
  }

  public countAffectedUsers(customerId?: string, config?: RequestConfig): Observable<number> {
    return this.http.get<number>(`/api/whiteLabel/legalDocuments/affectedUsers${this.customerParam(customerId)}`,
      defaultHttpOptionsFromConfig(config));
  }

  public getPendingLegalDocuments(config?: RequestConfig): Observable<LegalDocumentsInfo> {
    return this.http.get<LegalDocumentsInfo>('/api/auth/legal/pending', defaultHttpOptionsFromConfig(config));
  }

  public getPendingLegalDocument(key: string, config?: RequestConfig): Observable<LegalDocumentInfo> {
    return this.http.get<LegalDocumentInfo>(`/api/auth/legal/pending/${key}`, defaultHttpOptionsFromConfig(config));
  }

  public acceptLegalDocuments(documents: AcceptedLegalDocument[], config?: RequestConfig): Observable<LoginResponse> {
    return this.http.post<LoginResponse>('/api/auth/legal/accept', documents, defaultHttpOptionsFromConfig(config));
  }

  public declineLegalDocuments(): Observable<void> {
    return this.http.post<void>('/api/auth/legal/decline', null, defaultHttpOptions(false, true));
  }

  public getUserLegalDocuments(config?: RequestConfig): Observable<LegalDocumentsInfo> {
    return this.http.get<LegalDocumentsInfo>('/api/user/legal/documents', defaultHttpOptionsFromConfig(config));
  }

  public getUserLegalDocument(key: string, config?: RequestConfig): Observable<LegalDocumentInfo> {
    return this.http.get<LegalDocumentInfo>(`/api/user/legal/documents/${key}`, defaultHttpOptionsFromConfig(config));
  }

  public getSignUpLegalDocuments(config?: RequestConfig): Observable<LegalDocumentsInfo> {
    return this.http.get<LegalDocumentsInfo>('/api/noauth/selfRegistration/legalDocuments', defaultHttpOptionsFromConfig(config));
  }

  public getSignUpLegalDocument(key: string, config?: RequestConfig): Observable<LegalDocumentInfo> {
    return this.http.get<LegalDocumentInfo>(`/api/noauth/selfRegistration/legalDocuments/${key}`, defaultHttpOptionsFromConfig(config));
  }

  public getSignUpLegalDocumentsConfig(config?: RequestConfig): Observable<SignUpLegalDocumentsConfig> {
    return this.http.get<SignUpLegalDocumentsConfig>('/api/whiteLabel/legalDocuments/signUp', defaultHttpOptionsFromConfig(config));
  }

  public getSignUpLegalDocumentText(key: string, signUpVersion: boolean, config?: RequestConfig): Observable<LegalDocumentInfo> {
    return this.http.get<LegalDocumentInfo>(`/api/whiteLabel/legalDocuments/signUp/${key}?signUpVersion=${signUpVersion}`,
      defaultHttpOptionsFromConfig(config));
  }

  public saveSignUpLegalDocuments(updates: SignUpLegalDocumentUpdate[], config?: RequestConfig): Observable<SignUpLegalDocumentsConfig> {
    return this.http.post<SignUpLegalDocumentsConfig>('/api/whiteLabel/legalDocuments/signUp', updates, defaultHttpOptionsFromConfig(config));
  }

  private customerParam(customerId?: string): string {
    return customerId ? `?customerId=${customerId}` : '';
  }
}
