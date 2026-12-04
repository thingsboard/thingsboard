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
import { AiNoTelemetryModalComponent } from '@home/components/ai/ai-no-telemetry-modal.component';
import { AiTipIfCutDirective, AiTooltipChainDirective } from '@home/components/ai/ai-tooltip';

@NgModule({
  declarations: [
    AiAssistantButtonComponent,
    AiMarkComponent,
    AiSparkComponent,
    AiTipDirective,
    AiFadeInImageDirective,
    AiSpinComponent,
    AiSevMarkComponent,
    AiNoTelemetryModalComponent,
    AiTooltipChainDirective,
    AiTipIfCutDirective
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
    AiNoTelemetryModalComponent,
    AiTooltipChainDirective,
    AiTipIfCutDirective
  ]
})
export class AiCoreModule {}
