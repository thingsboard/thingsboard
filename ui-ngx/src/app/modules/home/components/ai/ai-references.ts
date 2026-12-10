// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { SEVERITY_MARK } from '@home/components/ai/ai-text';
import { AiFile, aiFileMark, aiFileName } from '@home/components/ai/ai-file.models';
import { baseDetailsPageByEntityType, EntityType } from '@shared/models/entity-type.models';
import { aiEntityKind } from '@home/components/ai/ai-action.models';
import { aiSevMarkElement } from '@home/components/ai/ai-sev-mark.component';

export interface AiReference {
  name: string;
  entityType: string;
  id: string;
}

const SKIP = 'code, pre, a, .tb-chiplink, .k-ent';

export function decorateReferences(root: HTMLElement, references: AiReference[] | undefined): void {
  if (!references?.length) {
    return;
  }
  const linkable = references
    .filter(reference => reference.name?.trim().length >= 3)
    .sort((a, b) => b.name.length - a.name.length);
  if (!linkable.length) {
    return;
  }
  const pattern = new RegExp(`(?<![\\p{L}\\p{N}_])(${linkable.map(reference => escape(reference.name)).join('|')})(?![\\p{L}\\p{N}_])`, 'u');
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, {
    acceptNode: node => node.parentElement?.closest(SKIP) || !node.textContent?.trim() ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT
  });
  const nodes: Text[] = [];
  while (walker.nextNode()) {
    nodes.push(walker.currentNode as Text);
  }
  nodes.forEach(node => replaceIn(node, pattern, linkable));
}

const PLAIN_WORD = /^\p{Ll}+$/u;
const QUOTE_OPEN = /["'“‘«]$/u;
const QUOTE_CLOSE = /^["'”’»]/u;

function replaceIn(node: Text, pattern: RegExp, references: AiReference[]): void {
  let rest = node.textContent ?? '';
  let match = pattern.exec(rest);
  if (!match) {
    return;
  }
  const fragment = document.createDocumentFragment();
  while (match) {
    if (match.index > 0) {
      fragment.append(rest.slice(0, match.index));
    }
    const reference = references.find(item => item.name === match[1]);
    const before = rest.slice(0, match.index);
    const after = rest.slice(match.index + match[1].length);
    const standsAsName = !reference || !PLAIN_WORD.test(reference.name)
      || (node.textContent ?? '').trim() === reference.name || (QUOTE_OPEN.test(before) && QUOTE_CLOSE.test(after));
    fragment.append(reference && standsAsName ? chip(reference) : match[1]);
    rest = after;
    match = pattern.exec(rest);
  }
  if (rest) {
    fragment.append(rest);
  }
  node.replaceWith(fragment);
}

const SVG_ICONS = new Map<string, Promise<SVGElement | null>>();

function svgIcon(name: string): Promise<SVGElement | null> {
  let icon = SVG_ICONS.get(name);
  if (!icon) {
    const [namespace, file] = name.split(':');
    icon = namespace !== 'mdi' || !/^[a-z0-9-]+$/.test(file) ? Promise.resolve(null)
      : fetch(`./assets/mdi/${file}.svg`).then(response => response.ok ? response.text() : '').then(text => {
        const svg = new DOMParser().parseFromString(text, 'image/svg+xml').documentElement;
        return svg?.nodeName === 'svg' ? svg as unknown as SVGElement : null;
      }).catch(() => null);
    SVG_ICONS.set(name, icon);
  }
  return icon;
}

export function aiIconElement(name: string, className: string): HTMLElement {
  const icon = document.createElement('span');
  icon.setAttribute('aria-hidden', 'true');
  if (!name.includes(':')) {
    icon.className = 'mat-icon notranslate material-icons mat-ligature-font ' + className;
    icon.textContent = name;
    return icon;
  }
  icon.className = 'mat-icon notranslate ' + className;
  svgIcon(name).then(svg => {
    if (svg) {
      const copy = svg.cloneNode(true) as SVGElement;
      copy.setAttribute('width', '100%');
      copy.setAttribute('height', '100%');
      copy.setAttribute('fill', 'currentColor');
      copy.setAttribute('focusable', 'false');
      icon.replaceChildren(copy);
    }
  });
  return icon;
}

const REFERENCE_PAGES: Record<string, string> = {
  ALARM_RULE: '/alarms/alarm-rules',
  EDGE_RULE_CHAIN: '/edgeManagement/templates/ruleChains'
};

function chip(reference: AiReference): HTMLElement {
  const kind = aiEntityKind(reference.entityType);
  const code = document.createElement('code');
  code.className = 'k-ent';
  code.dataset.pal = kind.palette;
  code.append(aiIconElement(kind.icon, 'k-ent-ic'), reference.name);
  const base = REFERENCE_PAGES[reference.entityType] ?? baseDetailsPageByEntityType.get(reference.entityType as EntityType);
  if (!base || !reference.id) {
    return code;
  }
  const link = document.createElement('a');
  link.className = 'tb-chiplink';
  link.href = `${base}/${reference.id}`;
  code.append(chipChevron());
  link.append(code);
  return link;
}

export function chipChevron(): HTMLElement {
  const chevron = document.createElement('span');
  chevron.className = 'mat-icon notranslate material-icons mat-ligature-font tb-chip-go';
  chevron.setAttribute('aria-hidden', 'true');
  chevron.textContent = 'chevron_right';
  return chevron;
}

function escape(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

export function decorateLinks(root: HTMLElement, newTab: string): void {
  root.querySelectorAll<HTMLAnchorElement>('a[href]:not(.tb-chiplink)').forEach(link => {
    if (link.closest('pre, code') || link.origin === location.origin || !/^https?:$/.test(link.protocol)) {
      return;
    }
    link.target = '_blank';
    link.rel = 'noopener noreferrer';
    if (link.querySelector('.k-ext')) {
      return;
    }
    const last = lastText(link);
    const tail = document.createElement('span');
    tail.className = 'k-ext-tail';
    if (last) {
      const text = last.textContent ?? '';
      const cut = text.trimEnd().lastIndexOf(' ') + 1;
      tail.append(text.slice(cut));
      last.textContent = text.slice(0, cut);
      last.after(tail);
    } else {
      link.append(tail);
    }
    const icon = document.createElement('span');
    icon.className = 'mat-icon notranslate material-icons mat-ligature-font k-ext';
    icon.setAttribute('aria-hidden', 'true');
    icon.textContent = 'north_east';
    tail.append(icon);
    const hidden = document.createElement('span');
    hidden.className = 'tb-ai-sr-only';
    hidden.textContent = ' ' + newTab;
    link.append(hidden);
  });
}

function lastText(root: Node): Text | null {
  for (let node = root.lastChild; node; node = node.previousSibling) {
    if (node.nodeType === Node.TEXT_NODE) {
      if (node.textContent?.trim()) {
        return node as Text;
      }
    } else {
      const found = lastText(node);
      if (found) {
        return found;
      }
    }
  }
  return null;
}

const SEVERITY_SKIP = 'code, pre, a, table, .k-sev, .tb-chiplink, .tb-rec, tb-ai-record, tb-ai-records';
const MARK_SKIP = 'code, pre, a, .k-sev, .tb-chiplink';

function aiHasSeverityMarks(text: string | undefined): boolean {
  return !!text && SEVERITY_MARK.test(text);
}

function severityChip(severity: string, label: (severity: string) => string): HTMLElement {
  const chip = document.createElement('span');
  chip.className = 'k-sev ' + severity.toLowerCase();
  chip.append(aiSevMarkElement(severity), label(severity));
  return chip;
}

function textNodes(root: HTMLElement, skip: string): Text[] {
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, {
    acceptNode: node => node.parentElement?.closest(skip) || !node.textContent?.trim() ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT
  });
  const nodes: Text[] = [];
  while (walker.nextNode()) {
    nodes.push(walker.currentNode as Text);
  }
  return nodes;
}

function replaceMatches(node: Text, pattern: RegExp, chip: (match: RegExpExecArray) => Node | null): void {
  let rest = node.textContent ?? '';
  let match = pattern.exec(rest);
  if (!match) {
    return;
  }
  const fragment = document.createDocumentFragment();
  while (match) {
    if (match.index > 0) {
      fragment.append(rest.slice(0, match.index));
    }
    fragment.append(chip(match) ?? match[0]);
    rest = rest.slice(match.index + match[0].length);
    match = pattern.exec(rest);
  }
  if (rest) {
    fragment.append(rest);
  }
  node.replaceWith(fragment);
}

export function decorateSeverities(root: HTMLElement, severities: string[] | undefined, label: (severity: string) => string): void {
  if (aiHasSeverityMarks(root.textContent ?? '')) {
    const lone = new RegExp('^\\s*' + SEVERITY_MARK.source + '\\s*$');
    root.querySelectorAll('code').forEach(code => {
      const match = !code.closest('pre') ? lone.exec(code.textContent ?? '') : null;
      if (match) {
        code.replaceWith(severityChip(match[1], label));
      }
    });
    textNodes(root, MARK_SKIP).forEach(node => replaceMatches(node, SEVERITY_MARK, match => severityChip(match[1], label)));
    decorateAlarmTables(root);
    return;
  }
  if (!severities?.length) {
    return;
  }
  const pattern = new RegExp(`(?<![\\p{L}\\p{N}_])(${severities.map(severity => severity.toLowerCase()).join('|')})(?![\\p{L}\\p{N}_])`, 'iu');
  const chipped = new Set<string>();
  textNodes(root, SEVERITY_SKIP).forEach(node => replaceMatches(node, pattern, match => {
    const severity = match[1].toUpperCase();
    if (chipped.has(severity)) {
      return null;
    }
    chipped.add(severity);
    return severityChip(severity, label);
  }));
}

function decorateAlarmTables(root: HTMLElement): void {
  root.querySelectorAll('table').forEach(table => {
    const rows = Array.from(table.querySelectorAll('tbody tr'));
    const columns = table.querySelectorAll('thead th').length;
    if (columns < 4 || !rows.length || !rows.every(row => row.children[2]?.querySelector('.k-sev'))) {
      return;
    }
    table.classList.add('k-alarms');
    rows.forEach(row => {
      const [alarm, device] = [row.children[0] as HTMLElement, row.children[1] as HTMLElement];
      if (!alarm.querySelector('.k-cell-meta') && device?.textContent?.trim()) {
        const meta = document.createElement('span');
        meta.className = 'k-cell-meta';
        meta.append(...Array.from(device.childNodes).map(node => node.cloneNode(true)));
        alarm.append(meta);
      }
    });
  });
}

const HINT_KINDS: Record<string, {kind: string; icon: string}> = {
  note: {kind: 'note', icon: 'info_outline'},
  tip: {kind: 'tip', icon: 'lightbulb_outline'},
  'heads-up': {kind: 'heads-up', icon: 'outlined_flag'}
};

export function decorateHints(root: HTMLElement): void {
  root.querySelectorAll<HTMLElement>('blockquote').forEach(quote => {
    const paragraph = quote.querySelector('p') ?? quote;
    const first = paragraph.firstChild;
    const match = first?.nodeType === Node.TEXT_NODE ? /^\s*(note|tip|heads-up)\s*:\s*/i.exec(first.textContent ?? '') : null;
    if (!match) {
      return;
    }
    const hint = HINT_KINDS[match[1].toLowerCase()];
    first.textContent = (first.textContent ?? '').slice(match[0].length);
    const box = document.createElement('div');
    box.className = 'k-hint agent-hint ' + hint.kind;
    const icon = document.createElement('mat-icon');
    icon.className = 'mat-icon material-icons mat-icon-no-color';
    icon.setAttribute('aria-hidden', 'true');
    icon.textContent = hint.icon;
    const text = document.createElement('span');
    paragraph.querySelectorAll('strong').forEach(strong => {
      const lead = document.createElement('b');
      lead.append(...Array.from(strong.childNodes));
      strong.replaceWith(lead);
    });
    text.append(...Array.from(paragraph.childNodes));
    box.append(icon, text);
    quote.replaceWith(box);
  });
}

const VALUE_CODE = /^([^:\n]{1,60}):\s+(.+)$/;
const NUMBER = /^([-−]?\d+(?:\.\d+)?)(.*)$/;

export function decorateValues(root: HTMLElement, readings: Array<{key: string; values: string[]}> | undefined): void {
  if (!readings?.length) {
    return;
  }
  root.querySelectorAll<HTMLElement>('code').forEach(code => {
    if (code.closest('pre, a, .k-ent, .k-tel') || code.children.length) {
      return;
    }
    const match = VALUE_CODE.exec(code.textContent?.trim() ?? '');
    const reading = match ? readings.find(item => item.key === match[1].trim()) : undefined;
    if (!match || !reading) {
      return;
    }
    const written = match[2].trim();
    const number = NUMBER.exec(written);
    let value: string;
    let unit = '';
    if (number && reading.values.some(item => Number(item) === Number(number[1].replace('−', '-')))) {
      value = number[1].replace('-', '−');
      unit = number[2].trim();
    } else if (reading.values.includes(written)) {
      value = written;
    } else {
      return;
    }
    const chip = document.createElement('span');
    chip.className = 'k-tel';
    const key = document.createElement('code');
    key.className = 'k-tel-key';
    key.textContent = reading.key;
    const shown = document.createElement('span');
    shown.className = 'k-tel-val';
    shown.append(value);
    if (unit) {
      const unitEl = document.createElement('span');
      unitEl.className = 'k-tel-unit';
      unitEl.textContent = unit;
      shown.append(unitEl);
    }
    chip.append(key, shown);
    code.replaceWith(chip);
  });
}

export function decorateFileChips(root: HTMLElement, files: ReadonlyMap<string, AiFile>, shown: string | null): void {
  if (!files.size) {
    return;
  }
  root.querySelectorAll<HTMLElement>('code').forEach(code => {
    if (code.closest('pre, a, .k-ent, .k-tel, .art-chip') || code.children.length) {
      return;
    }
    const file = files.get(code.textContent?.trim() ?? '');
    if (!file) {
      return;
    }
    const chip = document.createElement('button');
    chip.type = 'button';
    chip.className = 'art-chip' + (file.name === shown ? ' on' : '');
    chip.dataset.file = file.name;
    chip.setAttribute('aria-pressed', String(file.name === shown));
    chip.setAttribute('aria-label', `${file.name}, ${file.lines} · ${file.size}`);
    const icon = document.createElement('span');
    icon.className = 'mat-icon notranslate material-icons-round mat-ligature-font';
    icon.setAttribute('aria-hidden', 'true');
    icon.textContent = aiFileMark(file);
    const parts = aiFileName(file.name);
    const name = document.createElement('span');
    name.className = 'art-name';
    name.textContent = parts.base;
    if (parts.ext) {
      const ext = document.createElement('span');
      ext.className = 'art-ext';
      ext.textContent = parts.ext;
      name.append(ext);
    }
    chip.append(icon, name);
    code.replaceWith(chip);
  });
}
