// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, DestroyRef, OnInit } from '@angular/core';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { PageComponent } from '@shared/components/page.component';
import { FormGroupDirective, UntypedFormBuilder, UntypedFormGroup, Validators } from '@angular/forms';
import { HasConfirmForm } from '@core/guards/confirm-on-exit.guard';
import { SelfRegistrationService } from '@core/http/self-register.service';
import { CaptchaParams, SelfRegistrationType, WebSelfRegistrationParams } from '@shared/models/self-register.models';
import { deepClone } from '@core/utils';
import { ActionNotificationShow } from '@core/notification/notification.actions';
import { TranslateService } from '@ngx-translate/core';
import { EntityType } from '@shared/models/entity-type.models';
import { DomainDialogComponent } from '@home/pages/admin/oauth2/domains/domain-dialog.component';
import { Domain } from '@shared/models/oauth2.models';
import { MatDialog } from '@angular/material/dialog';
import { BaseData } from '@shared/models/base-data';
import { EntityId } from '@shared/models/id/entity-id';
import { Operation, Resource } from '@shared/models/security.models';
import {
  RecipientNotificationDialogComponent,
  RecipientNotificationDialogData
} from '@home/pages/notification/recipient/recipient-notification-dialog.component';
import { NotificationTarget } from '@shared/models/notification.models';
import { EditorOptions } from 'hugerte';
import { defaultHugeRteOptions } from '@shared/models/hugerte/hugerte.models';
import { DialogService } from '@core/services/dialog.service';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { LegalDocumentsService } from '@core/http/legal-documents.service';
import { getCurrentAuthState } from '@core/auth/auth.selectors';
import {
  legalDocumentTitleTranslations,
  MAIN_LEGAL_DOCUMENTS,
  PRIVACY_POLICY,
  SignUpLegalDocument,
  SignUpLegalDocumentsConfig,
  SignUpLegalDocumentUpdate,
  TERMS_OF_USE
} from '@shared/models/legal-documents.models';
import {
  LegalDocumentDialogComponent,
  LegalDocumentDialogData
} from '@shared/components/legal/legal-document-dialog.component';
import { forkJoin, Observable, of } from 'rxjs';
import { catchError, filter, map, mergeMap } from 'rxjs/operators';

@Component({
    selector: 'tb-self-registration',
    templateUrl: './self-registration.component.html',
    styleUrls: ['./self-registration.component.scss', './settings-card.scss'],
    standalone: false
})
export class SelfRegistrationComponent extends PageComponent implements OnInit, HasConfirmForm {

  selfRegistrationFormGroup: UntypedFormGroup;
  selfRegistrationParams: WebSelfRegistrationParams;
  registerLink: string;

  entityTypes = EntityType;

  deleteDisabled = true;

  hugeRteOptions: Partial<EditorOptions> = defaultHugeRteOptions({
    plugins: ['link', 'table', 'image', 'code', 'fullscreen', 'lists'],
    menubar: 'edit insert tools view format table',
    toolbar_mode: 'sliding',
    toolbar: 'fontfamily fontsize | bold italic  strikethrough  forecolor backcolor ' +
      '| link table image | alignleft aligncenter alignright alignjustify  ' +
      '| numlist bullist outdent indent | blocks | removeformat code | fullscreen',
    height: 380,
    resize: true
  });

  // sign-up versions are sanitized like the Legal documents, which drop embedded images
  signUpHugeRteOptions: Partial<EditorOptions> = {...this.hugeRteOptions, paste_data_images: false};

  showMainLoadingBar = false;

  readonly EntityType = EntityType;
  readonly operation = Operation;
  readonly resource = Resource;
  readonly TERMS_OF_USE = TERMS_OF_USE;
  readonly PRIVACY_POLICY = PRIVACY_POLICY;

  readonly whiteLabelingAllowed = getCurrentAuthState(this.store).whiteLabelingAllowed;
  signUpLegalConfig: SignUpLegalDocumentsConfig;
  signUpLegalForm: UntypedFormGroup;
  private pageForm: UntypedFormGroup;
  private signUpEditorsPristine = new Map<string, boolean>();
  private signUpEditingKeys = new Set<string>();
  private savedSignUpTexts = new Map<string, string>();

  constructor(protected store: Store<AppState>,
              private dialog: MatDialog,
              private dialogService: DialogService,
              private selfRegistrationService: SelfRegistrationService,
              private legalDocumentsService: LegalDocumentsService,
              private translate: TranslateService,
              private fb: UntypedFormBuilder,
              private destroyRef: DestroyRef) {
    super();
  }

  ngOnInit() {
    this.buildSelfRegistrationForm();
    this.selfRegistrationService.getSelfRegistrationParams().subscribe(
      (selfRegistrationParams) => {
        this.onSelfRegistrationParamsLoaded(selfRegistrationParams);
      }
    );
    this.legalDocumentsService.getSignUpLegalDocumentsConfig({ignoreErrors: true}).pipe(
      catchError(() => of(null))
    ).subscribe(config => this.setSignUpLegalConfig(config));
  }

  signUpDocument(key: string): SignUpLegalDocument {
    return this.signUpLegalConfig?.documents?.find(document => document.key === key);
  }

  signUpForm(key: string): UntypedFormGroup {
    return this.signUpLegalForm.get(key) as UntypedFormGroup;
  }

  // the sign-up page uses Legal documents for this document while it is turned on there, as it is or in a sign-up version
  showSignUpLegalDocument(key: string): boolean {
    return !!this.signUpLegalConfig?.active && !!this.signUpDocument(key)?.document;
  }

  signUpCustomized(key: string): boolean {
    return this.signUpForm(key).get('customized').value;
  }

  signUpEditing(key: string): boolean {
    return this.signUpEditingKeys.has(key);
  }

  baseTitle(key: string): string {
    return this.signUpDocument(key)?.document?.title || this.translate.instant(legalDocumentTitleTranslations.get(key));
  }

  signUpTitle(key: string): string {
    return (this.signUpCustomized(key) && this.signUpForm(key).get('title').value) || this.baseTitle(key);
  }

  signUpMeta(key: string): string {
    const document = this.signUpDocument(key);
    if (this.signUpCustomized(key)) {
      const version = this.translate.instant('self-registration.sign-up-version');
      return document?.signUp ? version : `${version} · ${this.translate.instant('self-registration.not-saved')}`;
    }
    return this.translate.instant(document?.document?.source === 'SYSTEM' ? 'self-registration.inherited-from-system'
      : 'self-registration.your-legal-documents');
  }

  viewLegalDocument(key: string) {
    const customized = this.signUpCustomized(key);
    this.dialog.open<LegalDocumentDialogComponent, LegalDocumentDialogData, boolean>(LegalDocumentDialogComponent, {
      disableClose: false,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data: {
        title: this.signUpTitle(key),
        text$: customized ? of(this.signUpForm(key).get('text').value ?? '')
          : this.legalDocumentsService.getSignUpLegalDocumentText(key, false).pipe(map(info => info.text ?? ''))
      }
    });
  }

  // a sign-up version starts as a copy of the Legal documents text or of the old self-registration text
  editForSignUp(key: string, text?: string) {
    if (this.signUpCustomized(key) && text == null) {
      this.signUpEditingKeys.add(key);
      return;
    }
    const text$: Observable<string> = text != null ? of(text)
      : this.legalDocumentsService.getSignUpLegalDocumentText(key, false).pipe(map(info => info.text ?? ''));
    text$.subscribe(value => {
      this.signUpForm(key).patchValue({customized: true, title: '', text: value, requireAgain: false});
      this.updateSignUpValidators(key);
      this.signUpForm(key).markAsDirty();
      this.signUpEditingKeys.add(key);
    });
  }

  cancelSignUpEdit(key: string) {
    const signUp = this.signUpDocument(key)?.signUp;
    if (!signUp) {
      this.resetToLegalDocuments(key);
      return;
    }
    this.signUpEditingKeys.delete(key);
    this.signUpForm(key).reset({customized: true, title: signUp.title ?? '', text: this.savedSignUpTexts.get(key) ?? '', requireAgain: false});
    this.updateSignUpValidators(key);
  }

  resetToLegalDocuments(key: string) {
    this.signUpEditingKeys.delete(key);
    const form = this.signUpForm(key);
    form.patchValue({customized: false, title: '', text: '', requireAgain: false});
    this.updateSignUpValidators(key);
    if (this.signUpDocument(key)?.signUp) {
      form.markAsDirty();
    } else {
      form.markAsPristine();
    }
  }

  signUpEditorStarting(key: string) {
    this.signUpEditorsPristine.set(key, !this.signUpForm(key).dirty);
  }

  // the editor reformats the saved HTML when it starts, which is not a change made by the user
  signUpEditorReady(key: string) {
    if (this.signUpEditorsPristine.get(key)) {
      this.signUpForm(key).markAsPristine();
    }
  }

  canSave(): boolean {
    const paramsDirty = this.selfRegistrationFormGroup.dirty;
    const legalDirty = this.signUpLegalForm.dirty;
    return (paramsDirty || legalDirty) && !(paramsDirty && this.selfRegistrationFormGroup.invalid)
      && !(legalDirty && this.signUpLegalForm.invalid);
  }

  private setSignUpLegalConfig(config: SignUpLegalDocumentsConfig) {
    const saved = (config?.documents ?? []).filter(document => document.signUp);
    const texts$ = saved.length
      ? forkJoin(saved.map(document => this.legalDocumentsService.getSignUpLegalDocumentText(document.key, true)))
      : of([]);
    texts$.subscribe(texts => {
      this.signUpLegalConfig = config;
      this.signUpEditingKeys.clear();
      for (const key of MAIN_LEGAL_DOCUMENTS) {
        const signUp = this.signUpDocument(key)?.signUp;
        const text = texts.find(info => info.key === key)?.text ?? '';
        this.savedSignUpTexts.set(key, text);
        this.signUpForm(key).reset({customized: !!signUp, title: signUp?.title ?? '', text, requireAgain: false});
        this.updateSignUpValidators(key);
      }
    });
  }

  private updateSignUpValidators(key: string) {
    const text = this.signUpForm(key).get('text');
    text.setValidators(this.signUpCustomized(key) ? [Validators.required] : []);
    text.updateValueAndValidity({emitEvent: false});
  }

  private signUpLegalDocumentUpdates(): SignUpLegalDocumentUpdate[] {
    const updates: SignUpLegalDocumentUpdate[] = [];
    for (const key of MAIN_LEGAL_DOCUMENTS) {
      const form = this.signUpForm(key);
      const saved = !!this.signUpDocument(key)?.signUp;
      if (form.get('customized').value) {
        if (form.dirty || !saved) {
          const value = form.value;
          updates.push({key, title: value.title, text: value.text, requireAgain: value.requireAgain});
        }
      } else if (saved) {
        updates.push({key, reset: true});
      }
    }
    return updates;
  }

  // a new, reset or required-again version changes what the customers created by the sign-up accept
  private confirmSignUpLegalDocuments(updates: SignUpLegalDocumentUpdate[]): Observable<boolean> {
    if (!updates.some(update => update.reset || update.requireAgain || !this.signUpDocument(update.key)?.signUp)) {
      return of(true);
    }
    return this.dialogService.confirm(
      this.translate.instant('legal-documents.confirm-title'),
      this.translate.instant('self-registration.sign-up-version-warning'),
      this.translate.instant('action.cancel'),
      this.translate.instant('action.save')
    );
  }

  buildSelfRegistrationForm() {
    this.selfRegistrationFormGroup = this.fb.group({
      domainId: [null, [Validators.required]],
      captcha: this.fb.group({
        version: ['v3', Validators.required],
        siteKey: ['', Validators.required],
        secretKey: ['', Validators.required],
        logActionName: ['']
      }),
      notificationRecipient: [null, Validators.required],
      title: [null, [Validators.maxLength(200)]],
      permissions: [null],
      defaultDashboard: this.fb.group({
        id: [null],
        fullscreen: [false]
      }),
      privacyPolicy: [null],
      showPrivacyPolicy: [true],
      termsOfUse: [null],
      showTermsOfUse: [true]
    });
    this.signUpLegalForm = this.fb.group(Object.fromEntries(MAIN_LEGAL_DOCUMENTS.map(key => [key, this.fb.group({
      customized: [false],
      title: ['', [Validators.maxLength(255)]],
      text: [''],
      requireAgain: [false]
    })])));
    this.pageForm = this.fb.group({params: this.selfRegistrationFormGroup, signUpLegal: this.signUpLegalForm});
    this.selfRegistrationFormGroup.get('defaultDashboard.id').valueChanges.pipe(
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(() => {
      this.updateDisabledState();
    });
  }

  private updateDisabledState() {
    const defaultDashboardId = this.selfRegistrationFormGroup.get('defaultDashboard.id').value;
    if (defaultDashboardId) {
      this.selfRegistrationFormGroup.get('defaultDashboard.fullscreen').enable();
    } else {
      this.selfRegistrationFormGroup.get('defaultDashboard.fullscreen').disable();
    }
  }

  save(): void {
    const updates = this.signUpLegalDocumentUpdates();
    const legal$: Observable<boolean> = updates.length ? this.confirmSignUpLegalDocuments(updates).pipe(
      filter(confirmed => confirmed),
      mergeMap(() => this.legalDocumentsService.saveSignUpLegalDocuments(updates)),
      map(config => {
        this.setSignUpLegalConfig(config);
        return true;
      })
    ) : of(true);
    legal$.subscribe(() => {
      if (!this.selfRegistrationFormGroup.dirty) {
        return;
      }
      this.selfRegistrationParams = {...this.selfRegistrationParams,
        ...this.selfRegistrationParamsFromFormValue(this.selfRegistrationFormGroup.value)};
      this.selfRegistrationParams.type = SelfRegistrationType.WEB;
      this.selfRegistrationService.saveSelfRegistrationParams(this.selfRegistrationParams).subscribe(
        (selfRegistrationParams) => {
          this.onSelfRegistrationParamsLoaded(selfRegistrationParams);
        }
      );
    });
  }

  delete(form: FormGroupDirective): void {
    this.dialogService.confirm(
      this.translate.instant('mobile.self-registration.reset-self-registration-title'),
      this.translate.instant('mobile.self-registration.reset-self-registration-text'),
    ).subscribe(res => {
      if (res) {
        this.selfRegistrationService.deleteSelfRegistrationParams().subscribe(() => {
          this.onSelfRegistrationParamsLoaded(null);
          this.registerLink = '';
          form.resetForm({captcha: {version: 'v3'}});
        });
      }
    })
  }

  confirmForm(): UntypedFormGroup {
    return this.pageForm;
  }

  onActivationLinkCopied() {
    this.store.dispatch(new ActionNotificationShow(
      {
        message: this.translate.instant('user.activation-link-copied-message'),
        type: 'success',
        target: 'registrationLinkContent',
        duration: 750,
        verticalPosition: 'top',
        horizontalPosition: 'left'
      }));
  }

  domainChange(domain: BaseData<EntityId>) {
    if (domain?.name?.length) {
      this.registerLink = this.selfRegistrationService.getRegistrationLink(domain.name);
    } else {
      this.registerLink = '';
    }
  }

  createDomain(name: string) {
    this.dialog.open<DomainDialogComponent, {name?: string}, Domain>(DomainDialogComponent, {
      disableClose: true,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data: {
        name
      }
    }).afterClosed()
      .subscribe((domain) => {
        if (domain) {
          this.selfRegistrationFormGroup.get('domainId').patchValue(domain.id);
          this.selfRegistrationFormGroup.get('domainId').markAsDirty();
        }
      });
  }

  createTarget(name: string) {
    this.dialog.open<RecipientNotificationDialogComponent, RecipientNotificationDialogData,
      NotificationTarget>(RecipientNotificationDialogComponent, {
      disableClose: true,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data: {
        name
      }
    }).afterClosed()
      .subscribe((res) => {
        if (res) {
          this.selfRegistrationFormGroup.get('notificationRecipient').setValue(res.id);
        }
      })
  }

  private onSelfRegistrationParamsLoaded(selfRegistrationParams: WebSelfRegistrationParams) {
    this.selfRegistrationParams = selfRegistrationParams || {
      type: SelfRegistrationType.WEB,
      enabled: true
    } as WebSelfRegistrationParams;
    this.deleteDisabled = !this.selfRegistrationParams.domainId;
    const selfRegistrationFormValue = deepClone(this.selfRegistrationParams);
    if (selfRegistrationFormValue.title?.length) {
      selfRegistrationFormValue.title = this.convertHTMLToText(selfRegistrationFormValue.title);
    }
    if (!selfRegistrationFormValue.permissions) {
      selfRegistrationFormValue.permissions = [];
    }
    if (selfRegistrationFormValue.showPrivacyPolicy == null) {
      selfRegistrationFormValue.showPrivacyPolicy = true;
    }
    if (selfRegistrationFormValue.showTermsOfUse == null) {
      selfRegistrationFormValue.showTermsOfUse = false;
    }
    if (!selfRegistrationFormValue.captcha) {
      selfRegistrationFormValue.captcha = {} as CaptchaParams;
    }
    selfRegistrationFormValue.captcha.version = selfRegistrationFormValue.captcha.version || 'v3';
    this.selfRegistrationFormGroup.reset(selfRegistrationFormValue);
    this.updateDisabledState();
  }

  private selfRegistrationParamsFromFormValue(selfRegistrationParams: WebSelfRegistrationParams): WebSelfRegistrationParams {
    if (selfRegistrationParams.title?.length) {
      selfRegistrationParams.title = this.convertTextToHTML(selfRegistrationParams.title);
    }
    return selfRegistrationParams;
  }

  private convertTextToHTML(str: string): string {
    return str.replace(/\n/g, '<br/>');
  }

  private convertHTMLToText(str: string): string {
    return str.replace(/<br\s*\/?>/gi, '\n');
  }
}
