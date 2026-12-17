// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { NgModule } from '@angular/core';
import { CommonModule } from '@angular/common';
import { SharedModule } from '@shared/shared.module';
import { AiCoreModule } from '@home/components/ai/ai-core.module';
import { AiPromptInputComponent } from '@home/components/ai/ai-prompt-input.component';
import { AiCreditsComponent } from '@home/components/ai/ai-credits.component';
import { AiAttachmentsComponent } from '@home/components/ai/ai-attachments.component';
import { AiAttachmentPreviewDialogComponent } from '@home/components/ai/ai-attachment-preview-dialog.component';
import { AiShortcutsDialogComponent } from '@home/components/ai/ai-shortcuts-dialog.component';
import { AiMicMenuComponent } from '@home/components/ai/ai-mic-menu.component';

@NgModule({
  declarations: [
    AiPromptInputComponent,
    AiMicMenuComponent,
    AiCreditsComponent,
    AiAttachmentsComponent,
    AiAttachmentPreviewDialogComponent,
    AiShortcutsDialogComponent
  ],
  imports: [
    CommonModule,
    SharedModule,
    AiCoreModule
  ],
  exports: [
    AiCoreModule,
    AiPromptInputComponent,
    AiCreditsComponent,
    AiAttachmentsComponent
  ]
})
export class AiComposerModule {}
