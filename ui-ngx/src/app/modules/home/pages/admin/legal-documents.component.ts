// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, OnInit } from '@angular/core';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { PageComponent } from '@shared/components/page.component';
import { UntypedFormArray, UntypedFormBuilder, UntypedFormGroup, Validators } from '@angular/forms';
import { HasConfirmForm } from '@core/guards/confirm-on-exit.guard';
import { TranslateService } from '@ngx-translate/core';
import { EditorOptions } from 'hugerte';
import { defaultHugeRteOptions } from '@shared/models/hugerte/hugerte.models';
import { DialogService } from '@core/services/dialog.service';
import { ActionNotificationShow } from '@core/notification/notification.actions';
import { getCurrentAuthUser } from '@core/auth/auth.selectors';
import { Authority } from '@shared/models/authority.enum';
import { Operation, Resource } from '@shared/models/security.models';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { LegalDocumentsService } from '@core/http/legal-documents.service';
import { SelfRegistrationService } from '@core/http/self-register.service';
import { isNotEmptyStr } from '@core/utils';
import {
  isMainLegalDocument,
  LegalDocumentContentInfo,
  LegalDocumentEntry,
  LegalDocumentScope,
  LegalDocumentsConfig,
  LegalDocumentsUpdateRequest,
  LegalDocumentUpdate,
  legalDocumentTitleTranslations,
  MAIN_LEGAL_DOCUMENTS,
  MAX_OWN_ADDITIONAL_AGREEMENTS,
  PRIVACY_POLICY,
  ResolvedLegalDocument,
  TERMS_OF_USE
} from '@shared/models/legal-documents.models';
import { Observable, of } from 'rxjs';
import { filter, map, mergeMap } from 'rxjs/operators';

interface LegalDocumentModel {
  key: string;
  main: boolean;
  own: boolean;
  inherited?: ResolvedLegalDocument;
  content?: LegalDocumentContentInfo;
  removedByParent: boolean;
  initiallyEnabled: boolean;
  pristineBeforeEditor?: boolean;
  form: UntypedFormGroup;
}

type LegalDocumentsLevel = 'system' | 'tenant' | 'customer';

@Component({
  selector: 'tb-legal-documents',
  templateUrl: './legal-documents.component.html',
  styleUrls: ['./legal-documents.component.scss', './settings-card.scss'],
  standalone: false
})
export class LegalDocumentsComponent extends PageComponent implements OnInit, HasConfirmForm {

  readonly LegalDocumentScope = LegalDocumentScope;
  readonly scopes = [LegalDocumentScope.DIRECT, LegalDocumentScope.ALL_BELOW];
  readonly maxOwnAgreements = MAX_OWN_ADDITIONAL_AGREEMENTS;
  readonly = !this.userPermissionsService.hasGenericPermission(Resource.WHITE_LABELING, Operation.WRITE);
  readonly level: LegalDocumentsLevel = this.resolveLevel();

  hugeRteOptions: Partial<EditorOptions> = defaultHugeRteOptions({
    plugins: ['link', 'table', 'image', 'code', 'fullscreen', 'lists'],
    menubar: 'edit insert tools view format table',
    toolbar_mode: 'sliding',
    toolbar: 'blocks | bold italic underline strikethrough | link table image | alignleft aligncenter alignright alignjustify ' +
      '| numlist bullist outdent indent | removeformat code | fullscreen',
    height: 360,
    resize: true
  });

  form: UntypedFormGroup = this.fb.group({enabled: [false], documents: this.fb.array([])});
  models: LegalDocumentModel[] = [];
  inheritedEnabled = false;
  loaded = false;

  private savedEnabled = false;

  constructor(protected store: Store<AppState>,
              private legalDocumentsService: LegalDocumentsService,
              private selfRegistrationService: SelfRegistrationService,
              private userPermissionsService: UserPermissionsService,
              private dialogService: DialogService,
              private translate: TranslateService,
              private fb: UntypedFormBuilder) {
    super(store);
  }

  ngOnInit() {
    this.legalDocumentsService.getLegalDocumentsConfig().subscribe(config => this.setConfig(config));
  }

  confirmForm(): UntypedFormGroup {
    return this.form;
  }

  get mainDocuments(): LegalDocumentModel[] {
    return this.models.filter(model => model.main);
  }

  get additionalDocuments(): LegalDocumentModel[] {
    return this.models.filter(model => !model.main);
  }

  get ownAgreementsCount(): number {
    return this.models.filter(model => model.own).length;
  }

  get effectiveEnabled(): boolean {
    return this.inheritedEnabled || this.form.get('enabled').value;
  }

  documentTitle(model: LegalDocumentModel): string {
    const title = this.showEditor(model) ? model.form.get('title').value : null;
    return title || this.defaultTitle(model) || this.translate.instant('legal-documents.new-policy');
  }

  defaultTitle(model: LegalDocumentModel): string {
    if (model.inherited?.title) {
      return model.inherited.title;
    }
    return model.main ? this.translate.instant(legalDocumentTitleTranslations.get(model.key)) : '';
  }

  customizable(model: LegalDocumentModel): boolean {
    return !!model.inherited;
  }

  customized(model: LegalDocumentModel): boolean {
    return model.form.get('customized').value;
  }

  showEditor(model: LegalDocumentModel): boolean {
    return model.own || !this.customizable(model) || this.customized(model);
  }

  canRequireAgain(model: LegalDocumentModel): boolean {
    return !!model.content && this.showEditor(model);
  }

  isFirstOwn(model: LegalDocumentModel): boolean {
    return this.models.find(m => m.own) === model;
  }

  isLastOwn(model: LegalDocumentModel): boolean {
    return this.models[this.models.length - 1] === model;
  }

  editorStarting(model: LegalDocumentModel) {
    model.pristineBeforeEditor = !this.form.dirty;
  }

  // the editor reformats the saved HTML when it starts, which is not a change made by the user
  editorReady(model: LegalDocumentModel) {
    if (model.pristineBeforeEditor) {
      this.form.markAsPristine();
    }
  }

  customize(model: LegalDocumentModel) {
    this.legalDocumentsService.getInheritedLegalDocument(model.key).subscribe(document => {
      model.form.patchValue({customized: true, text: document.text ?? '', title: document.title ?? model.form.get('title').value});
      this.updateValidators(model);
      this.form.markAsDirty();
    });
  }

  reset(model: LegalDocumentModel) {
    model.form.patchValue({customized: false, text: '', requireAgain: false,
      title: model.main ? '' : model.inherited?.title ?? ''});
    this.updateValidators(model);
    this.form.markAsDirty();
  }

  addAgreement() {
    const model = this.createModel(null, false, true, undefined, '', undefined);
    model.form.patchValue({enabled: true, scope: LegalDocumentScope.DIRECT});
    model.initiallyEnabled = false;
    this.models.push(model);
    this.documentsArray.push(model.form);
    this.form.markAsDirty();
  }

  removeAgreement(model: LegalDocumentModel) {
    const index = this.models.indexOf(model);
    this.models.splice(index, 1);
    this.documentsArray.removeAt(index);
    this.form.markAsDirty();
  }

  moveAgreement(model: LegalDocumentModel, offset: number) {
    const index = this.models.indexOf(model);
    const target = index + offset;
    [this.models[index], this.models[target]] = [this.models[target], this.models[index]];
    const control = this.documentsArray.at(index);
    this.documentsArray.removeAt(index, {emitEvent: false});
    this.documentsArray.insert(target, control);
    this.form.markAsDirty();
  }

  importFromSelfRegistration() {
    this.selfRegistrationService.getSelfRegistrationParams().subscribe(params => {
      let imported = 0;
      const legacyTexts: [string, string][] = [[TERMS_OF_USE, params?.termsOfUse], [PRIVACY_POLICY, params?.privacyPolicy]];
      for (const [key, text] of legacyTexts) {
        const model = this.models.find(m => m.key === key);
        if (model && isNotEmptyStr(text)) {
          model.form.patchValue({customized: true, text});
          this.updateValidators(model);
          imported++;
        }
      }
      if (imported) {
        this.form.markAsDirty();
      }
      this.store.dispatch(new ActionNotificationShow({
        message: this.translate.instant(imported ? 'legal-documents.import-done' : 'legal-documents.import-nothing'),
        type: imported ? 'success' : 'info',
        duration: 3000,
        verticalPosition: 'bottom',
        horizontalPosition: 'right'
      }));
    });
  }

  save() {
    const request = this.buildRequest();
    this.confirmImpact().pipe(
      filter(confirmed => confirmed),
      mergeMap(() => this.legalDocumentsService.saveLegalDocumentsConfig(request))
    ).subscribe(config => {
      this.setConfig(config);
      this.store.dispatch(new ActionNotificationShow({
        message: this.translate.instant('legal-documents.saved'),
        type: 'success',
        duration: 1500,
        verticalPosition: 'bottom',
        horizontalPosition: 'right'
      }));
    });
  }

  undo() {
    this.legalDocumentsService.getLegalDocumentsConfig().subscribe(config => this.setConfig(config));
  }

  private get documentsArray(): UntypedFormArray {
    return this.form.get('documents') as UntypedFormArray;
  }

  private setConfig(config: LegalDocumentsConfig) {
    const entries = config.settings?.documents ?? {};
    const texts = config.texts ?? {};
    const inheritedDocuments = config.inherited?.documents ?? [];
    this.inheritedEnabled = !!config.inherited?.enabled;
    this.savedEnabled = config.settings?.enabled === true;
    const models: LegalDocumentModel[] = [];
    for (const key of MAIN_LEGAL_DOCUMENTS) {
      models.push(this.createModel(key, true, false, entries[key], texts[key], inheritedDocuments.find(doc => doc.key === key)));
    }
    for (const inherited of inheritedDocuments.filter(doc => !isMainLegalDocument(doc.key))) {
      models.push(this.createModel(inherited.key, false, false, entries[inherited.key], texts[inherited.key], inherited));
    }
    Object.keys(entries)
      .filter(key => !isMainLegalDocument(key) && !inheritedDocuments.some(doc => doc.key === key) && entries[key].content)
      .sort((a, b) => (entries[a].order ?? 0) - (entries[b].order ?? 0))
      .forEach(key => models.push(this.createModel(key, false, true, entries[key], texts[key], undefined)));
    this.models = models;
    this.form = this.fb.group({
      enabled: [this.savedEnabled],
      documents: this.fb.array(models.map(model => model.form))
    });
    if (this.readonly) {
      this.form.disable({emitEvent: false});
    }
    this.loaded = true;
  }

  private createModel(key: string, main: boolean, own: boolean, entry: LegalDocumentEntry, text: string,
                      inherited: ResolvedLegalDocument): LegalDocumentModel {
    const enabled = main ? true : (own ? entry?.enabled === true : entry?.enabled !== false);
    const form = this.fb.group({
      title: [entry?.content?.title ?? (main ? '' : inherited?.title ?? '')],
      customized: [own || !!entry?.content],
      text: [text ?? ''],
      enabled: [enabled],
      scope: [own ? (entry?.scope ?? LegalDocumentScope.ALL_BELOW) : null],
      requireAgain: [false]
    });
    const model: LegalDocumentModel = {
      key, main, own, inherited,
      content: entry?.content,
      removedByParent: own && !!entry && !entry.scope,
      initiallyEnabled: enabled,
      form
    };
    this.updateValidators(model);
    return model;
  }

  private updateValidators(model: LegalDocumentModel) {
    const textControl = model.form.get('text');
    const titleControl = model.form.get('title');
    textControl.setValidators(model.own || (this.customizable(model) && this.customized(model)) ? [Validators.required] : []);
    titleControl.setValidators(model.own ? [Validators.required, Validators.maxLength(255)] : [Validators.maxLength(255)]);
    textControl.updateValueAndValidity({emitEvent: false});
    titleControl.updateValueAndValidity({emitEvent: false});
  }

  private buildRequest(): LegalDocumentsUpdateRequest {
    const documents: LegalDocumentUpdate[] = [];
    let order = 0;
    for (const model of this.models) {
      const value = model.form.getRawValue();
      if (model.main) {
        if (this.showEditor(model) && isNotEmptyStr(value.text)) {
          documents.push({key: model.key, title: value.title || undefined, text: value.text, requireAgain: value.requireAgain});
        }
      } else if (model.own) {
        documents.push({key: model.key ?? undefined, title: value.title, text: value.text, enabled: value.enabled,
          scope: value.scope, order: order++, requireAgain: value.requireAgain});
      } else if (value.customized || !value.enabled) {
        documents.push({
          key: model.key,
          title: value.customized ? value.title : undefined,
          text: value.customized ? value.text : undefined,
          enabled: value.enabled ? undefined : false,
          requireAgain: value.customized && value.requireAgain
        });
      }
    }
    return {enabled: this.form.get('enabled').value, documents};
  }

  private confirmImpact(): Observable<boolean> {
    if (!this.effectiveEnabled) {
      return of(true);
    }
    const enabling = !this.inheritedEnabled && !this.savedEnabled;
    const prompting = this.models.filter(model => this.promptsUsers(model));
    if (!enabling && !prompting.length) {
      return of(true);
    }
    const allBelow = enabling || prompting.some(model => !model.own || model.form.get('scope').value === LegalDocumentScope.ALL_BELOW);
    return this.legalDocumentsService.countAffectedUsers(!allBelow).pipe(
      mergeMap(count => {
        let message = this.translate.instant(enabling ? 'legal-documents.enable-warning' : 'legal-documents.require-again-warning', {count});
        if (enabling && this.level === 'system') {
          message += ' ' + this.translate.instant('legal-documents.enable-system-warning');
        }
        return this.dialogService.confirm(
          this.translate.instant('legal-documents.confirm-title'),
          message,
          this.translate.instant('action.cancel'),
          this.translate.instant('action.save')
        );
      }),
      map(confirmed => !!confirmed)
    );
  }

  private promptsUsers(model: LegalDocumentModel): boolean {
    const value = model.form.getRawValue();
    if (value.requireAgain && this.canRequireAgain(model)) {
      return true;
    }
    return !model.main && value.enabled && !model.initiallyEnabled;
  }

  private resolveLevel(): LegalDocumentsLevel {
    const authority = getCurrentAuthUser(this.store).authority;
    if (authority === Authority.SYS_ADMIN) {
      return 'system';
    }
    return authority === Authority.TENANT_ADMIN ? 'tenant' : 'customer';
  }
}
