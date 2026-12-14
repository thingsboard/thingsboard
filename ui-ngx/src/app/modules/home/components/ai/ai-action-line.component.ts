// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, Component, computed, ElementRef, inject, input } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { of } from 'rxjs';
import { catchError, distinctUntilChanged, switchMap } from 'rxjs/operators';
import { AiRecordLoaderService } from '@home/components/ai/ai-record-loader.service';
import { AiRecordView } from '@home/components/ai/ai-record.models';
import { EntityId } from '@shared/models/id/entity-id';
import { TranslateService } from '@ngx-translate/core';
import { aiClockText } from '@home/components/ai/ai-text';
import { baseDetailsPageByEntityType, EntityType } from '@shared/models/entity-type.models';
import { AiDetailFact, AiDetailNames, aiParse, aiStepView } from '@home/components/ai/ai-action-detail.models';
import { aiFold, aiRevealOpened } from '@home/components/ai/ai-disclosure.component';
import {
  AiAction,
  aiConnectionCheckOf,
  aiEntityKind,
  aiActionDuration,
  aiActionMidText,
  aiActionText,
  aiActionWords,
  HUB_INSTALL_TOOLS
} from '@home/components/ai/ai-action.models';

@Component({
  selector: 'tb-ai-action-line',
  templateUrl: './ai-action-line.component.html',
  styleUrls: ['./ai-action-line.component.scss'],
  standalone: false,
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '[class.run]': 'action().status === "RUNNING"',
    '[class.fail]': 'action().status === "FAILURE"',
    '[class.stopped]': 'action().status === "STOPPED"'
  }
})
export class AiActionLineComponent {

  action = input.required<AiAction>();

  private translate = inject(TranslateService);

  private loader = inject(AiRecordLoaderService);

  hubVersionId = computed(() => {
    const action = this.action();
    const id = HUB_INSTALL_TOOLS.has(action.tool) && action.status !== 'RUNNING' ? (action.arguments as {versionId?: unknown})?.versionId : null;
    return typeof id === 'string' && id ? id : null;
  });

  private groupId = computed(() => {
    const affected = this.action().status === 'SUCCESS' ? this.action().affectedEntities ?? [] : [];
    const entity = this.action().tool === 'update_group_members' ? affected.find(item => item.entityType === EntityType.ENTITY_GROUP) : affected[0];
    return entity?.entityType === EntityType.ENTITY_GROUP ? entity.id : null;
  });

  private groupView = toSignal(toObservable(this.groupId).pipe(
    distinctUntilChanged(),
    switchMap(id => id ? this.loader.entity({entityType: EntityType.ENTITY_GROUP, id} as EntityId).pipe(catchError(() => of(null))) : of(null))
  ), {initialValue: null as AiRecordView | null});

  listing = toSignal(toObservable(this.hubVersionId).pipe(
    distinctUntilChanged(),
    switchMap(id => id ? this.loader.hub(id).pipe(catchError(() => of(null))) : of(null))
  ), {initialValue: null as AiRecordView | null});

  words = computed(() => aiActionWords(this.action().tool, this.action().arguments));

  more = input(0);

  group = input<AiAction[]>([]);

  grouped = computed(() => this.group().length > 1);

  groupViews = computed(() => this.grouped() ? this.group().map(action => ({
    id: action.executionId,
    words: aiActionText(this.translate, aiActionWords(action.tool, action.arguments), 'done'),
    view: aiStepView(action, this.names())
  })) : []);

  outcomeText = input<string>();

  autoApproved = input(false);

  linkEntity = input(true);

  outcomeChip = computed(() => {
    if (this.grouped()) {
      return null;
    }
    const affected = this.action().affectedEntities ?? [];
    const entity = this.action().tool === 'update_group_members'
      ? affected.find(item => item.entityType === EntityType.ENTITY_GROUP) ?? affected[0]
      : affected[0];
    const text = this.outcome();
    const match = entity && this.action().status === 'SUCCESS' ? /(?:^|\s)'(.{1,120}?)'(?=$|[\s.,:;!?)])/.exec(text) : null;
    if (!match) {
      return null;
    }
    const start = match.index + match[0].indexOf('\'');
    const alarmRule = entity.entityType === EntityType.CALCULATED_FIELD && this.isAlarmRule();
    const kind = aiEntityKind(entity.entityType, alarmRule);
    const base = alarmRule ? '/alarms/alarm-rules' : baseDetailsPageByEntityType.get(entity.entityType as EntityType);
    const groupUrl = entity.entityType === EntityType.ENTITY_GROUP ? this.groupView()?.url : undefined;
    return {
      before: text.slice(0, start),
      name: match[1],
      after: text.slice(match.index + match[0].length),
      icon: kind.icon,
      palette: kind.palette,
      link: this.linkEntity() ? (groupUrl ?? (base ? `${base}/${entity.id}` : null)) : null
    };
  });

  private isAlarmRule(): boolean {
    const action = this.action();
    if (action.tool === 'save_alarm_rule') {
      return true;
    }
    const result = aiParse(action.result) as {type?: unknown} | null;
    return action.tool === 'install_iot_hub_item' && result?.type === 'ALARM_RULE';
  }

  readonly runWords = computed(() => aiActionText(this.translate, this.words(), 'run'));

  readonly midWords = computed(() => aiActionMidText(this.translate, this.words()));

  readonly stoppedWords = computed(() => {
    const mid = this.midWords();
    return mid ? this.translate.instant('ai-assistant.work.stopped', {words: mid}) : this.running();
  });

  running = computed(() => this.more() > 0
    ? this.translate.instant('ai-assistant.work.more', {words: this.runWords(), count: this.more()})
    : this.action().progress ? `${this.runWords()} · ${this.action().progress}` : this.runWords());

  outcome = computed(() => {
    const group = this.group();
    if (group.length < 2) {
      return this.outcomeWords();
    }
    const words = this.outcomeWords();
    const said = (action: AiAction) => JSON.stringify(aiActionWords(action.tool, action.arguments));
    return group.every(action => said(action) === said(group[0]))
      ? this.translate.instant('ai-assistant.action.times', {words, count: group.length})
      : this.translate.instant('ai-assistant.work.more', {words, count: group.length - 1});
  });

  arrival = computed(() => {
    const action = this.action();
    const values = aiParse(action.arguments) as {waitSeconds?: unknown} | null;
    if (action.tool !== 'check_connection' || action.status !== 'SUCCESS' || !(Number(values?.waitSeconds) > 0)) {
      return null;
    }
    const check = aiConnectionCheckOf(action.result);
    if (!check?.dataArriving) {
      return null;
    }
    const time = aiClockText(check.arrivedAt ?? action.startedAt + (action.durationMs ?? 0), this.translate.currentLang);
    if (check.gateway) {
      return {text: this.translate.instant('ai-assistant.hand-over.gateway-connected', {name: check.name, time}), readings: []};
    }
    return {
      text: this.translate.instant('ai-assistant.hand-over.' + (!check.keyCount ? 'arrived-message' : check.keyCount === 1 ? 'arrived-key' : 'arrived-keys')
        + (check.name ? '-from' : ''), {name: check.name, time, count: check.keyCount}),
      readings: check.readings
    };
  });

  private outcomeWords(): string {
    const action = this.action();
    if (this.outcomeText()) {
      return this.outcomeText();
    }
    if (this.arrival()) {
      return this.arrival().text;
    }
    if (action.status === 'FAILURE') {
      return this.translate.instant('ai-assistant.action.failed', {words: this.midWords() ?? this.runWords()});
    }
    const words = this.words();
    return aiActionText(this.translate, words, 'done');
  }

  names = input<AiDetailNames>(new Map());

  facts = input<AiDetailFact[]>([]);

  detail = computed(() => {
    const view = aiStepView(this.action(), this.names());
    const facts = this.facts();
    const stages = this.action().stages ?? [];
    const done = this.action().status === 'SUCCESS' && this.action().progress ? [...stages, this.action().progress] : stages;
    const labelOf = (fact: AiDetailFact) => (fact.raw ? fact.label : this.translate.instant(fact.label) as string).trim().toLowerCase();
    const changed = new Set(facts.filter(fact => fact.change).map(labelOf));
    const own = changed.size ? view.blocks.map(block => block.type === 'facts' ? {...block, rows: block.rows.filter(fact => !changed.has(labelOf(fact)))} : block)
      .filter(block => block.type !== 'facts' || block.rows.length) : view.blocks;
    const blocks = [...(done.length ? [{type: 'list' as const, label: {key: 'ai-assistant.detail.stages'}, rows: done}] : []),
      ...own, ...(facts.length ? [{type: 'facts' as const, rows: facts}] : [])];
    return {...view, blocks};
  });

  failure = computed(() => {
    const action = this.action();
    if (action.status !== 'FAILURE') {
      return null;
    }
    const reason = this.reason(action.result);
    const unchanged = this.translate.instant('ai-assistant.failed.nothing-changed');
    return reason ? `${/[.!?…]$/.test(reason) ? reason : reason + '.'} ${unchanged}` : unchanged;
  });

  took = computed(() => {
    const group = this.group();
    const ms = group.length > 1
      ? Math.max(...group.map(action => action.startedAt + (action.durationMs ?? 0))) - Math.min(...group.map(action => action.startedAt))
      : this.action().durationMs;
    if (ms == null) {
      return this.autoApproved() ? this.translate.instant('ai-assistant.action.done-auto') : '';
    }
    const time = aiActionDuration(this.translate, ms);
    return this.translate.instant(this.autoApproved() ? 'ai-assistant.action.took-auto' : 'ai-assistant.action.took', {time});
  });

  hasDetails = computed(() => this.grouped() || !!this.detail().askedFor || !!this.detail().blocks.length || !!this.took());

  private host = inject(ElementRef<HTMLElement>);

  panelId = 'k-det-' + Math.random().toString(36).slice(2, 10);

  private key = computed(() => 'action:' + this.action().executionId);

  private fold = aiFold(() => this.key());

  open = this.fold.open;

  mark = computed<'check' | 'fail' | 'web' | 'auto'>(() => {
    if (this.action().status === 'FAILURE') {
      return 'fail';
    }
    if (this.action().tool === 'search_web') {
      return 'web';
    }
    return this.autoApproved() ? 'auto' : 'check';
  });

  lineParts = computed(() => {
    const chip = this.outcomeChip();
    const split = (text: string) => {
      const trimmed = text.trimEnd();
      const cut = trimmed.lastIndexOf(' ') + 1;
      return {start: trimmed.slice(0, cut), last: trimmed.slice(cut)};
    };
    if (!chip) {
      const {start, last} = split(this.outcome());
      return {head: start, chip: null, middle: '', tail: last, chipLast: null};
    }
    if (!chip.after.trim()) {
      return {head: chip.before, chip: null, middle: '', tail: '', chipLast: chip};
    }
    const {start, last} = split(chip.after);
    return {head: chip.before, chip, middle: start, tail: last, chipLast: null};
  });

  toggle(event?: Event): void {
    event?.stopPropagation();
    if (this.fold.toggle()) {
      setTimeout(() => aiRevealOpened(this.host.nativeElement));
    }
  }

  lineClicked(event: MouseEvent): void {
    if (!this.hasDetails() || (event.target as HTMLElement).closest('a, button, input')) {
      return;
    }
    this.toggle();
  }


  private reason(result?: string): string | undefined {
    const text = result?.trim();
    if (!text || text.startsWith('{') || text.startsWith('[')) {
      return undefined;
    }
    const line = text.split('\n')[0].trim();
    return line.length > 300 ? line.slice(0, 300) + '…' : line;
  }
}
