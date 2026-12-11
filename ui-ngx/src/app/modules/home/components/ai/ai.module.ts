// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { NgModule } from '@angular/core';
import { CommonModule } from '@angular/common';
import { SharedModule } from '@shared/shared.module';
import { AiComposerModule } from '@home/components/ai/ai-composer.module';
import { AiAssistantPanelComponent } from '@home/components/ai/ai-assistant-panel.component';
import { AiChatMessagesComponent } from '@home/components/ai/ai-chat-messages.component';
import { AiChatComponent } from '@home/components/ai/ai-chat.component';
import { AiApprovalCardComponent } from '@home/components/ai/ai-approval-card.component';
import { AiCreditsOutComponent } from '@home/components/ai/ai-credits-out.component';
import { AiLimitOutComponent } from '@home/components/ai/ai-limit-out.component';
import { AiLoadLinesComponent } from '@home/components/ai/ai-load-lines.component';
import { AiChatTitleComponent } from '@home/components/ai/ai-chat-title.component';
import { AiWorkLineComponent } from '@home/components/ai/ai-work-line.component';
import { AiActionLineComponent } from '@home/components/ai/ai-action-line.component';
import { AiActionDetailComponent } from '@home/components/ai/ai-action-detail.component';
import { AiRunSummaryComponent } from '@home/components/ai/ai-run-summary.component';
import { AiStartedFromComponent } from '@home/components/ai/ai-started-from.component';
import { AiRecordComponent } from '@home/components/ai/ai-record.component';
import { AiRecordCardComponent } from '@home/components/ai/ai-record-card.component';
import { AiRecordsComponent } from '@home/components/ai/ai-records.component';
import { AiCardActionsComponent } from '@home/components/ai/ai-card-actions.component';
import { AiDisclosureComponent } from '@home/components/ai/ai-disclosure.component';
import { AiQuestionComponent } from '@home/components/ai/ai-question.component';
import { AiNumberFieldComponent } from '@home/components/ai/ai-number-field.component';
import { AiSecretFieldComponent } from '@home/components/ai/ai-secret-field.component';
import { AiColorFieldComponent } from '@home/components/ai/ai-color-field.component';
import { AiDatePanelComponent } from '@home/components/ai/ai-date-panel.component';
import { AiStepMarkComponent } from '@home/components/ai/ai-step-mark.component';
import { AiPlanComponent } from '@home/components/ai/ai-plan.component';
import { AiHandOverComponent } from '@home/components/ai/ai-hand-over.component';
import { AiArtifactPaneComponent } from '@home/components/ai/ai-artifact-pane.component';
import { AiFileBodyComponent } from '@home/components/ai/ai-file-body.component';

@NgModule({
  declarations: [
    AiAssistantPanelComponent,
    AiChatComponent,
    AiChatMessagesComponent,
    AiApprovalCardComponent,
    AiCreditsOutComponent,
    AiLimitOutComponent,
    AiWorkLineComponent,
    AiActionLineComponent,
    AiActionDetailComponent,
    AiRunSummaryComponent,
    AiStartedFromComponent,
    AiRecordComponent,
    AiRecordCardComponent,
    AiRecordsComponent,
    AiCardActionsComponent,
    AiDisclosureComponent,
    AiQuestionComponent,
    AiNumberFieldComponent,
    AiSecretFieldComponent,
    AiColorFieldComponent,
    AiDatePanelComponent,
    AiStepMarkComponent,
    AiPlanComponent,
    AiHandOverComponent,
    AiArtifactPaneComponent,
    AiFileBodyComponent,
    AiLoadLinesComponent,
    AiChatTitleComponent
  ],
  imports: [
    CommonModule,
    SharedModule,
    AiComposerModule
  ],
  exports: [
    AiComposerModule,
    AiLoadLinesComponent,
    AiChatTitleComponent,
    AiWorkLineComponent,
    AiRunSummaryComponent,
    AiAssistantPanelComponent,
    AiChatComponent,
    AiChatMessagesComponent,
    AiApprovalCardComponent,
    AiCreditsOutComponent,
    AiLimitOutComponent,
    AiQuestionComponent,
    AiPlanComponent,
    AiHandOverComponent,
    AiArtifactPaneComponent,
    AiFileBodyComponent,
    AiRecordComponent,
    AiRecordCardComponent,
    AiRecordsComponent,
    AiCardActionsComponent,
    AiDisclosureComponent
  ]
})
export class AiModule {}
