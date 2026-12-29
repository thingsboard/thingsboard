// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { Component, OnInit } from '@angular/core';
import { UserService } from '@core/http/user.service';
import { User } from '@shared/models/user.model';
import { Authority } from '@shared/models/authority.enum';
import { PageComponent } from '@shared/components/page.component';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { UntypedFormBuilder, UntypedFormGroup, Validators } from '@angular/forms';
import { HasConfirmForm } from '@core/guards/confirm-on-exit.guard';
import { ActionAuthUpdateUserDetails } from '@core/auth/auth.actions';
import { environment as env } from '@env/environment';
import { ActionSettingsChangeLanguage } from '@core/settings/settings.actions';
import { ActivatedRoute } from '@angular/router';
import { isDefinedAndNotNull, isNotEmptyStr, validateEmail } from '@core/utils';
import { getCurrentAuthState } from '@core/auth/auth.selectors';
import { AuthService } from '@core/auth/auth.service';
import { UnitSystem, UnitSystems } from '@shared/models/unit.models';
import { UnitService } from '@core/services/unit.service';
import { Operation, Resource } from '@shared/models/security.models';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { AiAssistantPanelService } from '@core/services/ai-assistant-panel.service';
import { map, switchMap } from 'rxjs/operators';
import { LegalDocumentsService } from '@core/http/legal-documents.service';
import { LegalDocumentInfo } from '@shared/models/legal-documents.models';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

@Component({
    selector: 'tb-profile',
    templateUrl: './profile.component.html',
    styleUrls: ['./profile.component.scss'],
    standalone: false
})
export class ProfileComponent extends PageComponent implements OnInit, HasConfirmForm {

  authorities = Authority;
  profile: UntypedFormGroup;
  user: User;
  languageList: [locelCode: string, localeLanguage: string];
  UnitSystems = UnitSystems;
  authState = getCurrentAuthState(this.store);
  readonly = !this.userPermissionsService.hasGenericPermission(Resource.PROFILE, Operation.WRITE);
  legalDocuments: LegalDocumentInfo[] = [];
  legalDocumentTextLoader = (key: string) => this.legalDocumentsService.getUserLegalDocument(key).pipe(map(info => info.text));

  constructor(protected store: Store<AppState>,
              private route: ActivatedRoute,
              private userService: UserService,
              private authService: AuthService,
              private unitService: UnitService,
              private fb: UntypedFormBuilder,
              private userPermissionsService: UserPermissionsService,
              private aiAssistantPanelService: AiAssistantPanelService,
              private legalDocumentsService: LegalDocumentsService,
            ) {
    super(store);
    this.aiAssistantPanelService.customizationReload$('PROFILE', () => !this.profile?.dirty).pipe(
      switchMap(() => this.userService.getUser(this.user.id.id, {ignoreLoading: true})),
      takeUntilDestroyed()
    ).subscribe(user => this.userLoaded(user));
  }

  ngOnInit() {
    this.buildProfileForm();
    this.languageList = this.route.snapshot.data.locales;
    this.userLoaded(this.route.snapshot.data.user);
    this.loadLegalDocuments();
  }

  private loadLegalDocuments() {
    const authUser = this.authState.authUser;
    if (authUser.authority === Authority.SYS_ADMIN || authUser.isPublic || authUser.impersonatedBy) {
      return;
    }
    this.legalDocumentsService.getUserLegalDocuments({ignoreLoading: true, ignoreErrors: true}).subscribe(
      info => this.legalDocuments = info.active ? info.documents : []
    );
  }

  private buildProfileForm() {
    this.profile = this.fb.group({
      email: ['', [Validators.required, validateEmail]],
      firstName: [''],
      lastName: [''],
      phone: [''],
      language: [''],
      unitSystem: [''],
      homeDashboardId: [null],
      homeDashboardHideToolbar: [true]
    });
    if (this.readonly) {
      this.profile.disable();
    }
  }

  save(): void {
    this.user = {...this.user, ...this.profile.value};
    if (!this.user.additionalInfo) {
      this.user.additionalInfo = {};
    }
    this.user.additionalInfo.homeDashboardId = this.profile.get('homeDashboardId').value;
    this.user.additionalInfo.homeDashboardHideToolbar = this.profile.get('homeDashboardHideToolbar').value;
    if (isNotEmptyStr(this.profile.get('language').value)) {
      this.user.additionalInfo.lang = this.profile.get('language').value;
    } else {
      delete this.user.additionalInfo.lang;
    }
    if (isNotEmptyStr(this.profile.get('unitSystem').value)) {
      this.user.additionalInfo.unitSystem = this.profile.get('unitSystem').value;
    } else {
      delete this.user.additionalInfo.unitSystem;
    }
    this.userService.saveUser(this.user).subscribe(
      (user) => {
        this.userLoaded(user);
        this.store.dispatch(new ActionAuthUpdateUserDetails({ userDetails: {
            additionalInfo: {...user.additionalInfo},
            authority: user.authority,
            createdTime: user.createdTime,
            tenantId: user.tenantId,
            customerId: user.customerId,
            email: user.email,
            phone: user.phone,
            firstName: user.firstName,
            id: user.id,
            lastName: user.lastName,
            customMenuId: user.customMenuId
          } }));
        this.store.dispatch(new ActionSettingsChangeLanguage({ userLang: user.additionalInfo.lang || env.defaultLang, reload: false, ignoredLoad: false }));
        this.unitService.setUnitSystem(this.user.additionalInfo.unitSystem);
        this.authService.refreshJwtToken(false);
      }
    );
  }

  private userLoaded(user: User) {
    this.user = user;
    this.profile.reset(user);
    let lang: string = null;
    let homeDashboardId;
    let homeDashboardHideToolbar = true;
    let unitSystem: UnitSystem = null;
    if (user.additionalInfo) {
      if (user.additionalInfo.lang) {
        lang = user.additionalInfo.lang;
      }
      homeDashboardId = user.additionalInfo.homeDashboardId;
      if (isDefinedAndNotNull(user.additionalInfo.homeDashboardHideToolbar)) {
        homeDashboardHideToolbar = user.additionalInfo.homeDashboardHideToolbar;
      }
      if (isNotEmptyStr(user.additionalInfo.unitSystem)) {
        unitSystem = user.additionalInfo.unitSystem;
      }
    }
    this.profile.get('language').setValue(lang);
    this.profile.get('unitSystem').setValue(unitSystem);
    this.profile.get('homeDashboardId').setValue(homeDashboardId);
    this.profile.get('homeDashboardHideToolbar').setValue(homeDashboardHideToolbar);
  }

  confirmForm(): UntypedFormGroup {
    return this.profile;
  }
}
