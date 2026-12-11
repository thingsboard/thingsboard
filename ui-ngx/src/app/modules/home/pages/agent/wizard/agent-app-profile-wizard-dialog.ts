// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { MatDialog } from '@angular/material/dialog';
import { Observable } from 'rxjs';
import { AgentAppProfile } from '@shared/models/agent.models';
import {
  AgentAppProfileWizardComponent,
  AgentAppProfileWizardData
} from '@home/pages/agent/wizard/agent-app-profile-wizard.component';

export function openAgentAppProfileWizard(
  dialog: MatDialog,
  data: AgentAppProfileWizardData,
  disableClose = true
): Observable<AgentAppProfile> {
  return dialog.open<AgentAppProfileWizardComponent, AgentAppProfileWizardData, AgentAppProfile>(
    AgentAppProfileWizardComponent, {
      disableClose,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog', 'tb-wide-dialog'],
      data
    }
  ).afterClosed();
}
