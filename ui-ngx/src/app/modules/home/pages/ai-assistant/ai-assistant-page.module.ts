// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { NgModule } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterModule } from '@angular/router';
import { SharedModule } from '@shared/shared.module';
import { AiModule } from '@home/components/ai/ai.module';
import { SolutionChatModule } from '@home/components/ai/solution/solution-chat.module';
import { AiAssistantComponent } from '@home/pages/ai-assistant/ai-assistant.component';
import { AiCliGuideComponent } from '@home/pages/ai-assistant/cli/ai-cli-guide.component';
import { AiSlotsPipe } from '@home/pages/ai-assistant/cli/ai-slots.pipe';

@NgModule({
  declarations: [
    AiAssistantComponent,
    AiCliGuideComponent,
    AiSlotsPipe
  ],
  imports: [
    CommonModule,
    SharedModule,
    AiModule,
    SolutionChatModule,
    RouterModule.forChild([{path: '', component: AiAssistantComponent}])
  ]
})
export class AiAssistantPageModule { }
