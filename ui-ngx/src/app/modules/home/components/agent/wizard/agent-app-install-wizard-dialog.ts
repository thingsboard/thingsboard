// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { MatDialog } from '@angular/material/dialog';
import { Observable } from 'rxjs';
import {
  AgentAppInstallWizardComponent,
  AgentAppInstallWizardData,
  AgentAppInstallWizardResult
} from '@home/components/agent/wizard/agent-app-install-wizard.component';

export function openAgentAppInstallWizard(
  dialog: MatDialog,
  data: AgentAppInstallWizardData
): Observable<AgentAppInstallWizardResult> {
  return dialog.open<AgentAppInstallWizardComponent, AgentAppInstallWizardData, AgentAppInstallWizardResult>(
    AgentAppInstallWizardComponent, {
      disableClose: false,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog', 'tb-wide-dialog'],
      data
    }
  ).afterClosed();
}
