// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { InjectionToken } from '@angular/core';
import { aiIconElement } from '@home/components/ai/ai-references';

/**
 * An action a reply can offer as a button: a link in the reply to `path?param=true` (for example
 * `/billing?cancelSubscription=true`), alone in its paragraph, shows as a button that runs the action in place.
 * Elsewhere, or when the user may not run it, the link stays a plain link to the page, which handles the parameter
 * itself.
 *
 * `available()` must answer synchronously; it is checked when the reply renders and again on click. A `destructive`
 * action (one that deletes something, even after a confirmation) shows in a warning style.
 *
 * Register each action as its own multi provider:
 * `{provide: AI_LINK_ACTIONS, multi: true, useFactory: (): AiLinkAction => ({path: '/billing', ...})}`
 */
export interface AiLinkAction {
  path: string;
  param: string;
  icon: string;
  destructive?: boolean;
  available(): boolean;
  run(): void;
}

export const AI_LINK_ACTIONS = new InjectionToken<AiLinkAction[]>('AI_LINK_ACTIONS');

const ACTION_CLASS = 'k-link-act';
const DESTRUCTIVE_CLASS = 'k-link-act-danger';

export function aiLinkActionOf(link: HTMLAnchorElement, actions: readonly AiLinkAction[]): AiLinkAction | null {
  if (!actions.length || link.origin !== location.origin) {
    return null;
  }
  const params = new URLSearchParams(link.search);
  return actions.find(action => link.pathname === action.path && params.get(action.param) === 'true') ?? null;
}

export function decorateLinkActions(root: HTMLElement, actions: readonly AiLinkAction[]): void {
  if (!actions.length) {
    return;
  }
  root.querySelectorAll<HTMLAnchorElement>('a[href]:not(.tb-chiplink):not(.' + ACTION_CLASS + ')').forEach(link => {
    const action = link.closest('pre, code') ? null : aiLinkActionOf(link, actions);
    if (!action || !action.available() || !standsAlone(link)) {
      return;
    }
    link.classList.add(ACTION_CLASS);
    link.classList.toggle(DESTRUCTIVE_CLASS, !!action.destructive);
    link.setAttribute('role', 'button');
    link.prepend(aiIconElement(action.icon, 'k-link-act-ic'));
  });
}

function standsAlone(link: HTMLAnchorElement): boolean {
  const paragraph = link.parentElement;
  return paragraph?.tagName === 'P' && Array.from(paragraph.childNodes)
    .every(node => node === link || (node.nodeType === Node.TEXT_NODE && !node.textContent?.trim()));
}
