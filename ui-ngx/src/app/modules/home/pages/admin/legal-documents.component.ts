// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, DestroyRef, OnInit } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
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
import { isNotEmptyStr } from '@core/utils';
import {
  isMainLegalDocument,
  LegalDocumentContentInfo,
  LegalDocumentEntry,
  LegalDocumentInfo,
  legalDocumentEditorOptions,
  LegalDocumentsConfig,
  LegalDocumentsUpdateRequest,
  LegalDocumentUpdate,
  legalDocumentTitleTranslations,
  MAIN_LEGAL_DOCUMENTS,
  MAX_OWN_ADDITIONAL_AGREEMENTS,
  ResolvedLegalDocument
} from '@shared/models/legal-documents.models';
import {
  LegalDocumentDialogComponent,
  LegalDocumentDialogData
} from '@shared/components/legal/legal-document-dialog.component';
import { MatDialog } from '@angular/material/dialog';
import { forkJoin, Observable, of } from 'rxjs';
import { filter, finalize, map, mergeMap } from 'rxjs/operators';

interface LegalDocumentModel {
  key: string;
  main: boolean;
  content?: LegalDocumentContentInfo;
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
    resize: true,
    ...legalDocumentEditorOptions
  });

  form: UntypedFormGroup = this.fb.group({useInherited: [false], documents: this.fb.array([])});
  models: LegalDocumentModel[] = [];
  inheritedDocuments: ResolvedLegalDocument[] = [];
  loaded = false;
  copying = false;

  private savedUseInherited = false;

  constructor(protected store: Store<AppState>,
              private legalDocumentsService: LegalDocumentsService,
              private userPermissionsService: UserPermissionsService,
              private dialogService: DialogService,
              private dialog: MatDialog,
              private translate: TranslateService,
              private fb: UntypedFormBuilder,
              private destroyRef: DestroyRef) {
    super(store);
  }

  ngOnInit() {
    this.legalDocumentsService.getLegalDocumentsConfig().subscribe(config => this.setConfig(config));
  }

  confirmForm(): UntypedFormGroup {
    return this.form;
  }

  get usesInherited(): boolean {
    return this.level !== 'system' && this.form.get('useInherited').value;
  }

  get additionalDocuments(): LegalDocumentModel[] {
    return this.models.filter(model => !model.main);
  }

  documentTitle(model: LegalDocumentModel): string {
    return model.form.get('title').value || this.defaultTitle(model) || this.translate.instant('legal-documents.new-policy');
  }

  defaultTitle(model: LegalDocumentModel): string {
    return model.main ? this.translate.instant(legalDocumentTitleTranslations.get(model.key)) : '';
  }

  inheritedTitle(document: ResolvedLegalDocument): string {
    return document.title || (isMainLegalDocument(document.key) ? this.translate.instant(legalDocumentTitleTranslations.get(document.key)) : '');
  }

  canRequireAgain(model: LegalDocumentModel): boolean {
    return !!model.content && model.form.get('enabled').value;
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

  viewInherited(document: ResolvedLegalDocument) {
    this.dialog.open<LegalDocumentDialogComponent, LegalDocumentDialogData, boolean>(LegalDocumentDialogComponent, {
      disableClose: false,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data: {
        title: this.inheritedTitle(document),
        text$: this.legalDocumentsService.getInheritedLegalDocument(document.key).pipe(map(info => info.text ?? ''))
      }
    });
  }

  addAgreement() {
    this.addModel(this.createModel(null, false, undefined, '', {title: '', enabled: true}));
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

  isFirstAgreement(model: LegalDocumentModel): boolean {
    return this.additionalDocuments[0] === model;
  }

  isLastAgreement(model: LegalDocumentModel): boolean {
    return this.models[this.models.length - 1] === model;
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
    this.inheritedDocuments = config.inherited?.documents ?? [];
    this.savedUseInherited = this.level !== 'system' && config.settings?.useInherited !== false;
    const models: LegalDocumentModel[] = [];
    // the own documents of a level that uses the documents from above are kept, and shown again when it stops using them
    if (!this.savedUseInherited || Object.values(entries).some(entry => entry.content)) {
      for (const key of MAIN_LEGAL_DOCUMENTS) {
        const entry = entries[key];
        models.push(this.createModel(key, true, entry, texts[key], {title: entry?.content?.title ?? '', enabled: entry?.enabled === true}));
      }
      Object.keys(entries)
        .filter(key => !isMainLegalDocument(key) && entries[key].content)
        .sort((a, b) => (entries[a].order ?? 0) - (entries[b].order ?? 0))
        .forEach(key => models.push(this.createModel(key, false, entries[key], texts[key], {
          title: entries[key].content.title ?? '',
          enabled: entries[key].enabled === true
        })));
    }
    this.models = models;
    this.form = this.fb.group({
      useInherited: [this.savedUseInherited],
      documents: this.fb.array(models.map(model => model.form))
    });
    this.form.get('useInherited').valueChanges.pipe(
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(useInherited => {
      if (!useInherited && !this.models.length && !this.copying) {
        this.copyInheritedDocuments();
      }
      // back to the saved inherited mode: own documents are not sent, so there is nothing to save
      if (useInherited && this.savedUseInherited) {
        this.form.markAsPristine();
      }
    });
    if (this.readonly) {
      this.form.disable({emitEvent: false});
    }
    this.loaded = true;
  }

  // a level starts its own documents from copies of the documents required above; the copies of other documents get new keys
  private copyInheritedDocuments() {
    const texts$: Observable<LegalDocumentInfo[]> = this.inheritedDocuments.length
      ? forkJoin(this.inheritedDocuments.map(document => this.legalDocumentsService.getInheritedLegalDocument(document.key)))
      : of([]);
    // an own set saved before the copies arrive would be empty and replace the documents above
    this.copying = true;
    texts$.pipe(
      finalize(() => this.copying = false)
    ).subscribe({next: infos => {
      for (const key of MAIN_LEGAL_DOCUMENTS) {
        const info = infos.find(document => document.key === key);
        this.addModel(this.createModel(key, true, undefined, info?.text ?? '', {title: info?.title ?? '', enabled: !!info}));
      }
      infos.filter(info => !isMainLegalDocument(info.key)).forEach(info =>
        this.addModel(this.createModel(null, false, undefined, info.text ?? '', {
          title: info.title ?? '',
          enabled: true
        })));
      this.form.markAsDirty();
    }, error: () => this.form.get('useInherited').setValue(true)});
  }

  private addModel(model: LegalDocumentModel) {
    this.models.push(model);
    this.documentsArray.push(model.form);
  }

  private createModel(key: string, main: boolean, entry: LegalDocumentEntry, text: string,
                      value: {title: string; enabled: boolean}): LegalDocumentModel {
    const form = this.fb.group({
      title: [value.title, main ? [Validators.maxLength(255)] : [Validators.required, Validators.maxLength(255)]],
      text: [text ?? ''],
      enabled: [value.enabled],
      requireAgain: [false]
    });
    // Terms of Use and Privacy Policy need text only while they are turned on
    const updateTextRequired = (enabled: boolean) => {
      form.get('text').setValidators(!main || enabled ? [Validators.required] : []);
      form.get('text').updateValueAndValidity({emitEvent: false});
    };
    updateTextRequired(value.enabled);
    form.get('enabled').valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(updateTextRequired);
    return {key, main, content: entry?.content, initiallyEnabled: !!entry?.content && value.enabled, form};
  }

  private buildRequest(): LegalDocumentsUpdateRequest {
    if (this.usesInherited) {
      return {useInherited: true, documents: []};
    }
    const documents: LegalDocumentUpdate[] = [];
    let order = 0;
    for (const model of this.models) {
      const value = model.form.getRawValue();
      if (model.main) {
        if (isNotEmptyStr(value.text) || value.enabled) {
          documents.push({key: model.key, title: value.title || undefined, text: value.text, enabled: value.enabled,
            requireAgain: this.requiresAgain(model)});
        }
      } else {
        documents.push({key: model.key ?? undefined, title: value.title, text: value.text, enabled: value.enabled,
          order: order++, requireAgain: this.requiresAgain(model)});
      }
    }
    return {useInherited: this.level === 'system' ? undefined : false, documents};
  }

  private confirmImpact(): Observable<boolean> {
    let messageKey: string;
    if (this.level !== 'system' && this.usesInherited !== this.savedUseInherited) {
      const required = this.usesInherited ? this.inheritedDocuments.length > 0 : this.models.some(model => model.form.get('enabled').value);
      if (!required) {
        return of(true);
      }
      messageKey = 'legal-documents.mode-change-warning';
    } else if (this.usesInherited) {
      return of(true);
    } else {
      const enabling = this.models.some(model => this.turnsOn(model));
      if (!enabling && !this.models.some(model => this.requiresAgain(model))) {
        return of(true);
      }
      messageKey = enabling ? 'legal-documents.enable-warning' : 'legal-documents.require-again-warning';
    }
    return this.legalDocumentsService.countAffectedUsers().pipe(
      mergeMap(count => {
        let message = this.translate.instant(messageKey, {count});
        if (messageKey === 'legal-documents.enable-warning' && this.level === 'system') {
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

  private turnsOn(model: LegalDocumentModel): boolean {
    return model.form.get('enabled').value && !model.initiallyEnabled;
  }

  private requiresAgain(model: LegalDocumentModel): boolean {
    return model.form.get('requireAgain').value && this.canRequireAgain(model);
  }

  private resolveLevel(): LegalDocumentsLevel {
    const authority = getCurrentAuthUser(this.store).authority;
    if (authority === Authority.SYS_ADMIN) {
      return 'system';
    }
    return authority === Authority.TENANT_ADMIN ? 'tenant' : 'customer';
  }
}
