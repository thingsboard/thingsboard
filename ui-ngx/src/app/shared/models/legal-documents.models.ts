// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1

import { EditorOptions } from 'hugerte';

export const TERMS_OF_USE = 'TERMS_OF_USE';
export const PRIVACY_POLICY = 'PRIVACY_POLICY';
export const MAIN_LEGAL_DOCUMENTS = [TERMS_OF_USE, PRIVACY_POLICY];
export const MAX_OWN_ADDITIONAL_AGREEMENTS = 10;

export const legalDocumentTitleTranslations = new Map<string, string>([
  [TERMS_OF_USE, 'legal-documents.terms-of-use'],
  [PRIVACY_POLICY, 'legal-documents.privacy-policy']
]);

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
  order?: number;
  content?: LegalDocumentContentInfo;
  lastRevision: number;
}

export interface LegalDocumentsSettings {
  useInherited?: boolean;
  documents: {[key: string]: LegalDocumentEntry};
}

export interface ResolvedLegalDocument {
  key: string;
  title?: string;
  source: string;
  revision: number;
  hash: string;
  required: boolean;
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
  order?: number;
  requireAgain?: boolean;
}

export interface LegalDocumentsUpdateRequest {
  useInherited?: boolean;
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
  document?: ResolvedLegalDocument;
  signUp?: LegalDocumentContentInfo;
}

export interface SignUpLegalDocumentsConfig {
  active: boolean;
  documents: SignUpLegalDocument[];
}

export interface SignUpLegalDocumentUpdate {
  key: string;
  title?: string;
  text?: string;
  requireAgain?: boolean;
  reset?: boolean;
}

// the server keeps only https and public gallery images, so the editors do not take embedded ones
export const legalDocumentEditorOptions: Partial<EditorOptions> = {
  paste_data_images: false,
  paste_preprocess: (_editor, args) => {
    args.content = args.content.replace(/<img\b[^>]*\bsrc\s*=\s*["']?data:[^>]*>/gi, '');
  }
};
