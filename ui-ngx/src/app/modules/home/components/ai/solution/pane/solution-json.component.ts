// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, Component, computed, EventEmitter, input, Output, viewChild } from '@angular/core';
import { AiFile, aiFileOf } from '@home/components/ai/ai-file.models';
import { AiFileBodyComponent, AiFileSaver } from '@home/components/ai/ai-file-body.component';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'tb-solution-json',
  templateUrl: './solution-json.component.html',
  styleUrls: ['./solution-json.component.scss'],
  standalone: false
})
export class SolutionJsonComponent {

  value = input<unknown>(null);

  fileName = input('solution.json');

  wrap = input(false);

  whitespace = input(false);

  @Output() applied = new EventEmitter<unknown>();

  @Output() discarded = new EventEmitter<void>();

  body = viewChild.required(AiFileBodyComponent);

  file = computed<AiFile>(() => aiFileOf('solution-json::' + this.fileName(),
    {name: this.fileName(), content: JSON.stringify(this.value() ?? null, null, 2) + '\n'}));

  error = computed(() => {
    const body = this.body();
    if (!body.editing()) {
      return '';
    }
    try {
      JSON.parse(body.draft());
      return '';
    } catch (e) {
      return (e as Error).message;
    }
  });

  readonly saver: AiFileSaver = content => {
    try {
      this.applied.emit(JSON.parse(content));
      return Promise.resolve(true);
    } catch {
      return Promise.resolve(false);
    }
  };

  text(): string {
    const body = this.body();
    return body.editing() ? body.draft() : this.file().content;
  }
}
