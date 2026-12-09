// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1

export const TERMS_OF_USE = 'TERMS_OF_USE';
export const PRIVACY_POLICY = 'PRIVACY_POLICY';
export const MAIN_LEGAL_DOCUMENTS = [TERMS_OF_USE, PRIVACY_POLICY];
export const MAX_OWN_ADDITIONAL_AGREEMENTS = 10;

export const legalDocumentTitleTranslations = new Map<string, string>([
  [TERMS_OF_USE, 'legal-documents.terms-of-use'],
  [PRIVACY_POLICY, 'legal-documents.privacy-policy']
]);

export enum LegalDocumentScope {
  DIRECT = 'DIRECT',
  ALL_BELOW = 'ALL_BELOW'
}

export enum LegalConsentChannel {
  WEB = 'WEB',
  SIGNUP = 'SIGNUP'
}

export interface LegalDocumentContentInfo {
  title?: string;
  revision: number;
  hash: string;
  updatedTs: number;
  updatedBy?: string;
}

export interface LegalDocumentEntry {
  enabled?: boolean;
  scope?: LegalDocumentScope;
  order?: number;
  content?: LegalDocumentContentInfo;
  lastRevision: number;
}

export interface LegalDocumentsSettings {
  enabled?: boolean;
  documents: {[key: string]: LegalDocumentEntry};
}

export interface ResolvedLegalDocument {
  key: string;
  title?: string;
  source: string;
  revision: number;
  hash: string;
  required: boolean;
  scope?: LegalDocumentScope;
  definedBy: string;
}

export interface ResolvedLegalDocuments {
  enabled: boolean;
  documents: ResolvedLegalDocument[];
}

export interface LegalDocumentsConfig {
  settings: LegalDocumentsSettings;
  texts: {[key: string]: string};
  inherited: ResolvedLegalDocuments;
}

export interface LegalDocumentUpdate {
  key?: string;
  title?: string;
  text?: string;
  enabled?: boolean;
  scope?: LegalDocumentScope;
  order?: number;
  requireAgain?: boolean;
}

export interface LegalDocumentsUpdateRequest {
  enabled: boolean;
  documents: LegalDocumentUpdate[];
}

export interface LegalAcceptance {
  source: string;
  revision: number;
  hash: string;
  acceptedTs: number;
  title?: string;
  appTitle?: string;
  channel: LegalConsentChannel;
}

export interface LegalDocumentInfo {
  key: string;
  title?: string;
  source?: string;
  revision: number;
  hash: string;
  text?: string;
  acceptance?: LegalAcceptance;
}

export interface LegalDocumentsInfo {
  active: boolean;
  appTitle?: string;
  documents: LegalDocumentInfo[];
}

export interface AcceptedLegalDocument {
  key: string;
  source?: string;
  revision: number;
  hash: string;
}

export const isMainLegalDocument = (key: string): boolean => MAIN_LEGAL_DOCUMENTS.includes(key);

export const toAcceptedLegalDocument = (document: LegalDocumentInfo): AcceptedLegalDocument => ({
  key: document.key,
  source: document.source,
  revision: document.revision,
  hash: document.hash
});

export interface SignUpLegalDocument {
  key: string;
  title?: string;
  revision: number;
  customized: boolean;
}

export const signUpLegalDocumentsEnabled = (config: LegalDocumentsConfig, ownAllowed: boolean): boolean =>
  (ownAllowed && config?.settings?.enabled === true) || !!config?.inherited?.enabled;

// Mirrors LegalDocumentsResolver for the users of the tenant's customers
export const resolveSignUpLegalDocuments = (config: LegalDocumentsConfig, ownAllowed: boolean): Map<string, SignUpLegalDocument> => {
  const documents = new Map<string, SignUpLegalDocument>();
  if (!signUpLegalDocumentsEnabled(config, ownAllowed)) {
    return documents;
  }
  const entries = ownAllowed ? config.settings?.documents ?? {} : {};
  for (const key of MAIN_LEGAL_DOCUMENTS) {
    const content = entries[key]?.content;
    const inherited = config.inherited?.documents?.find(doc => doc.key === key);
    if (content) {
      documents.set(key, {key, title: content.title ?? inherited?.title, revision: content.revision, customized: true});
    } else if (inherited) {
      documents.set(key, {key, title: inherited.title, revision: inherited.revision, customized: false});
    }
  }
  return documents;
};
