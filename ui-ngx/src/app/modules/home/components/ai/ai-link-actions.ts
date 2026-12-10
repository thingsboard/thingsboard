// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { InjectionToken } from '@angular/core';

/**
 * An action a reply can offer as a button: a link in the reply to `path?param=true` (for example
 * `/billing?cancelSubscription=true`) shows as a button that runs the action in place, or as plain text when the user
 * may not run it. Without the chat the same link still opens the page, which handles the parameter itself.
 */
export interface AiLinkAction {
  path: string;
  param: string;
  icon: string;
  available(): boolean;
  run(): void;
}

export const AI_LINK_ACTIONS = new InjectionToken<AiLinkAction[]>('AI_LINK_ACTIONS');

const ACTION_CLASS = 'k-link-act';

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
  root.querySelectorAll<HTMLAnchorElement>('a[href]:not(.tb-chiplink)').forEach(link => {
    const action = link.closest('pre, code') ? null : aiLinkActionOf(link, actions);
    if (!action) {
      return;
    }
    if (!action.available()) {
      link.replaceWith(...Array.from(link.childNodes));
      return;
    }
    if (link.classList.contains(ACTION_CLASS)) {
      return;
    }
    link.classList.add(ACTION_CLASS);
    link.setAttribute('role', 'button');
    const icon = document.createElement('span');
    icon.className = 'mat-icon notranslate material-icons mat-ligature-font';
    icon.setAttribute('aria-hidden', 'true');
    icon.textContent = action.icon;
    link.prepend(icon);
  });
}
