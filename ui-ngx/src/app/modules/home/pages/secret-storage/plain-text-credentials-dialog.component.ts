// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, Inject } from '@angular/core';
import { DialogComponent } from '@shared/components/dialog.component';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { Router } from '@angular/router';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import {
  PlainTextCredentialFinding,
  PlainTextCredentialPlace,
  plainTextCredentialPlaceTranslationMap,
  PlainTextCredentialsCheckResult
} from '@shared/models/secret-storage.models';
import { EntityType } from '@shared/models/entity-type.models';
import { getEntityDetailsPageURL } from '@core/utils';

export interface PlainTextCredentialsDialogData {
  result: PlainTextCredentialsCheckResult;
}

interface PlainTextCredentialRow {
  name: string;
  nameIsTranslation: boolean;
  detailsUrl: string;
  queryParams?: {[key: string]: string};
  ruleNodeName?: string;
  path: string;
}

interface PlainTextCredentialGroup {
  title: string;
  rows: PlainTextCredentialRow[];
}

type SettingsPlace = PlainTextCredentialPlace.MAIL_SETTINGS | PlainTextCredentialPlace.SMS_SETTINGS |
  PlainTextCredentialPlace.NOTIFICATION_SETTINGS | PlainTextCredentialPlace.VERSION_CONTROL_SETTINGS;

// a Record, so a settings place without a page does not compile
const settingsPages: Record<SettingsPlace, {url: string; name: string}> = {
  [PlainTextCredentialPlace.MAIL_SETTINGS]: {url: '/settings/outgoing-mail', name: 'admin.outgoing-mail-settings'},
  [PlainTextCredentialPlace.SMS_SETTINGS]: {url: '/settings/notifications', name: 'admin.notifications-settings'},
  [PlainTextCredentialPlace.NOTIFICATION_SETTINGS]: {url: '/settings/notifications', name: 'admin.notifications-settings'},
  [PlainTextCredentialPlace.VERSION_CONTROL_SETTINGS]: {url: '/settings/repository', name: 'admin.repository-settings'}
};

@Component({
    selector: 'tb-plain-text-credentials-dialog',
    templateUrl: './plain-text-credentials-dialog.component.html',
    styleUrls: ['./plain-text-credentials-dialog.component.scss'],
    standalone: false
})
export class PlainTextCredentialsDialogComponent extends DialogComponent<PlainTextCredentialsDialogComponent> {

  groups: PlainTextCredentialGroup[];
  count: number;
  checkedTs: number;
  shown: number;

  constructor(protected store: Store<AppState>,
              protected router: Router,
              @Inject(MAT_DIALOG_DATA) public data: PlainTextCredentialsDialogData,
              public dialogRef: MatDialogRef<PlainTextCredentialsDialogComponent>) {
    super(store, router, dialogRef);
    const findings = data.result?.findings ?? {};
    this.groups = Object.values(PlainTextCredentialPlace)
      .filter(place => findings[place]?.length)
      .map(place => ({
        title: plainTextCredentialPlaceTranslationMap.get(place),
        rows: findings[place].map(finding => this.toRow(finding))
      }));
    this.checkedTs = data.result?.checkedTs;
    this.count = data.result?.count ?? 0;
    this.shown = this.groups.reduce((sum, group) => sum + group.rows.length, 0);
  }

  close(): void {
    this.dialogRef.close();
  }

  private toRow(finding: PlainTextCredentialFinding): PlainTextCredentialRow {
    const row: PlainTextCredentialRow = {
      name: finding.entityName,
      nameIsTranslation: false,
      detailsUrl: null,
      ruleNodeName: finding.ruleNodeName,
      path: finding.path
    };
    switch (finding.place) {
      case PlainTextCredentialPlace.RULE_NODE:
        row.detailsUrl = finding.edgeTemplate
          ? `/edgeManagement/templates/ruleChains/${finding.entityId}`
          : getEntityDetailsPageURL(finding.entityId, EntityType.RULE_CHAIN);
        break;
      case PlainTextCredentialPlace.INTEGRATION:
        row.detailsUrl = finding.edgeTemplate
          ? `/edgeManagement/templates/integrations/${finding.entityId}`
          : getEntityDetailsPageURL(finding.entityId, EntityType.INTEGRATION);
        break;
      case PlainTextCredentialPlace.OAUTH2_CLIENT:
        row.detailsUrl = getEntityDetailsPageURL(finding.entityId, EntityType.OAUTH2_CLIENT);
        break;
      case PlainTextCredentialPlace.AI_MODEL:
        row.detailsUrl = '/settings/ai-models';
        // the entities table reads textSearch with decodeURI, so a raw '%' in the name would break the page
        row.queryParams = {textSearch: encodeURI(finding.entityName)};
        break;
      case PlainTextCredentialPlace.MAIL_SETTINGS:
      case PlainTextCredentialPlace.SMS_SETTINGS:
      case PlainTextCredentialPlace.NOTIFICATION_SETTINGS:
      case PlainTextCredentialPlace.VERSION_CONTROL_SETTINGS: {
        const page = settingsPages[finding.place];
        row.name = page.name;
        row.nameIsTranslation = true;
        row.detailsUrl = page.url;
        break;
      }
      default: {
        // does not compile when a new place is added to PlainTextCredentialPlace without handling it here
        const unhandled: never = finding.place;
        return unhandled;
      }
    }
    return row;
  }
}
