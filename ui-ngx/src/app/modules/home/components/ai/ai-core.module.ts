// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { NgModule } from '@angular/core';
import { CommonModule } from '@angular/common';
import { SharedModule } from '@shared/shared.module';
import { AiAssistantButtonComponent } from '@home/components/ai/ai-assistant-button.component';
import { AiMarkComponent } from '@home/components/ai/ai-mark.component';
import { AiSparkComponent } from '@home/components/ai/ai-spark.component';
import { AiTipDirective } from '@home/components/ai/ai-tip.directive';
import { AiFadeInImageDirective } from '@home/components/ai/ai-fade-in-image.directive';
import { AiSpinComponent } from '@home/components/ai/ai-spin.component';
import { AiSevMarkComponent } from '@home/components/ai/ai-sev-mark.component';
import { AiLoadingModalComponent } from '@home/components/ai/ai-loading-modal.component';
import { AiNoTelemetryModalComponent } from '@home/components/ai/ai-no-telemetry-modal.component';

@NgModule({
  declarations: [
    AiAssistantButtonComponent,
    AiMarkComponent,
    AiSparkComponent,
    AiTipDirective,
    AiFadeInImageDirective,
    AiSpinComponent,
    AiSevMarkComponent,
    AiLoadingModalComponent,
    AiNoTelemetryModalComponent
  ],
  imports: [
    CommonModule,
    SharedModule
  ],
  exports: [
    AiAssistantButtonComponent,
    AiMarkComponent,
    AiSparkComponent,
    AiTipDirective,
    AiFadeInImageDirective,
    AiSpinComponent,
    AiSevMarkComponent,
    AiLoadingModalComponent,
    AiNoTelemetryModalComponent
  ]
})
export class AiCoreModule {}
