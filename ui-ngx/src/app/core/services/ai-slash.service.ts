// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { inject, Injectable, NgZone } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';

export interface AiSlashComposer {
  field(): HTMLTextAreaElement | undefined;
  focusEnd(): void;
}

export interface AiSlashOpener {
  canOpen(): boolean;
  open(): void;
}

@Injectable({
  providedIn: 'root'
})
export class AiSlashService {

  private zone = inject(NgZone);
  private dialog = inject(MatDialog);
  private composers = new Set<AiSlashComposer>();
  private opener: AiSlashOpener | null = null;
  private blocks = new Set<object>();
  private listening = false;

  addComposer(composer: AiSlashComposer): () => void {
    this.listen();
    this.composers.add(composer);
    return () => this.composers.delete(composer);
  }

  setOpener(opener: AiSlashOpener): () => void {
    this.listen();
    this.opener = opener;
    return () => {
      if (this.opener === opener) {
        this.opener = null;
      }
    };
  }

  block(): () => void {
    const token = {};
    this.blocks.add(token);
    return () => this.blocks.delete(token);
  }

  private listen(): void {
    if (this.listening) {
      return;
    }
    this.listening = true;
    this.zone.runOutsideAngular(() => document.addEventListener('keydown', event => this.onKeydown(event)));
  }

  private onKeydown(event: KeyboardEvent): void {
    if (event.key !== '/' || event.metaKey || event.ctrlKey || event.altKey || event.defaultPrevented || this.dialog.openDialogs.length
      || (event.target as HTMLElement)?.closest?.('input, textarea, select, [contenteditable], [role="combobox"], [role="listbox"], [role="menu"], [role="menuitem"]')
      || document.querySelector('.cdk-overlay-container .mat-mdc-select-panel, .cdk-overlay-container .mat-mdc-menu-panel, .cdk-overlay-container .mat-mdc-autocomplete-panel')) {
      return;
    }
    const visible = Array.from(this.composers)
      .filter(composer => {
        const field = composer.field();
        return !!field?.offsetParent && !field.closest('tb-ai-assistant-panel:not(.open)');
      })
      .sort((a, b) => a.field().compareDocumentPosition(b.field()) & Node.DOCUMENT_POSITION_FOLLOWING ? -1 : 1);
    const last = visible[visible.length - 1];
    if (last) {
      event.preventDefault();
      this.zone.run(() => last.focusEnd());
      return;
    }
    if (!this.blocks.size && this.opener?.canOpen()) {
      event.preventDefault();
      this.zone.run(() => this.opener.open());
    }
  }
}
