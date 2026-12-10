// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { inject, Injectable, NgZone, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { MatDialog } from '@angular/material/dialog';
import { TranslateService } from '@ngx-translate/core';
import { firstValueFrom, Observable, of } from 'rxjs';
import { catchError, map, shareReplay, take, tap } from 'rxjs/operators';
import { defaultHttpOptions } from '@core/http/http-utils';
import { AuthService } from '@core/auth/auth.service';
import { AiDictationHandlers, AiDictationRun } from '@core/services/ai-dictation-run';

export interface AiDictationInfo {
  enabled: boolean;
  maxSeconds?: number;
}

export interface AiDictationComposer {
  element(): HTMLElement | undefined;
  hasFocus(): boolean;
  toggle(): void;
}

export interface AiDictationHandle {
  stop(): void;
}

export const AI_DICTATION_MOD = typeof navigator !== 'undefined' && /Mac|iPhone|iPad/.test(navigator.platform) ? '⌘' : 'Ctrl';

const OFF_RECHECK_MS = 60000;

@Injectable({
  providedIn: 'root'
})
export class AiDictationService {

  private http = inject(HttpClient);
  private zone = inject(NgZone);
  private dialog = inject(MatDialog);
  private translate = inject(TranslateService);
  private auth = inject(AuthService);

  readonly enabled = signal(false);

  private info$: Observable<AiDictationInfo> | null = null;
  private offSince = 0;
  private composers = new Set<AiDictationComposer>();
  private active: AiDictationHandle | null = null;
  private listening = false;

  getInfo(): Observable<AiDictationInfo> {
    if (this.info$ && this.offSince && Date.now() - this.offSince > OFF_RECHECK_MS) {
      this.info$ = null;
    }
    if (!this.info$) {
      this.offSince = 0;
      this.info$ = this.http.get<AiDictationInfo>('/api/ai/dictation/config', defaultHttpOptions(true, true)).pipe(
        map(info => ({enabled: !!info?.enabled && this.supported(), maxSeconds: info?.maxSeconds})),
        catchError(() => of({enabled: false})),
        tap(info => {
          this.enabled.set(info.enabled);
          this.offSince = info.enabled ? 0 : Date.now();
        }),
        shareReplay(1)
      );
    }
    return this.info$;
  }

  refresh(): void {
    this.info$ = null;
    this.getInfo().pipe(take(1)).subscribe();
  }

  turnedOff(): void {
    this.enabled.set(false);
    this.offSince = Date.now();
    this.info$ = of({enabled: false}).pipe(shareReplay(1));
  }

  addComposer(composer: AiDictationComposer): () => void {
    this.listen();
    this.composers.add(composer);
    return () => this.composers.delete(composer);
  }

  claim(handle: AiDictationHandle): void {
    if (this.active && this.active !== handle) {
      this.active.stop();
    }
    this.active = handle;
  }

  release(handle: AiDictationHandle): void {
    if (this.active === handle) {
      this.active = null;
    }
  }

  open(handlers: AiDictationHandlers, deviceId?: string | null): AiDictationRun {
    const run = new AiDictationRun({
      url: this.url(),
      token: () => this.freshToken(),
      language: this.translate.currentLang || navigator.language || 'en-US',
      deviceId
    }, handlers);
    run.start();
    return run;
  }

  private freshToken(): Promise<string> {
    if (AuthService.isJwtTokenValid()) {
      return Promise.resolve(AuthService.getJwtToken());
    }
    return firstValueFrom(this.auth.refreshJwtToken()).then(() => AuthService.getJwtToken());
  }

  private supported(): boolean {
    return typeof window !== 'undefined' && !!navigator.mediaDevices?.getUserMedia && typeof AudioWorkletNode !== 'undefined'
      && typeof WebSocket !== 'undefined' && window.isSecureContext;
  }

  private url(): string {
    const location = window.location;
    const secure = location.protocol === 'https:';
    const port = location.port || (secure ? '443' : '80');
    return `${secure ? 'wss:' : 'ws:'}//${location.hostname}:${port}/api/ws/ai/dictation`;
  }

  private listen(): void {
    if (this.listening) {
      return;
    }
    this.listening = true;
    this.zone.runOutsideAngular(() => document.addEventListener('keydown', event => this.onKeydown(event), true));
  }

  private onKeydown(event: KeyboardEvent): void {
    if (event.code !== 'Space' || !event.shiftKey || event.altKey || !(event.metaKey || event.ctrlKey) || event.repeat || !this.enabled()) {
      return;
    }
    if (this.active) {
      event.preventDefault();
      const active = this.active;
      this.zone.run(() => active.stop());
      return;
    }
    const modal = this.dialog.openDialogs.length > 0;
    const usable = Array.from(this.composers).filter(composer => {
      const element = composer.element();
      return !!element?.offsetParent && !element.closest('tb-ai-assistant-panel:not(.open)')
        && (!modal || !!element.closest('.cdk-overlay-container'));
    });
    if (!usable.length) {
      return;
    }
    const focused = usable.find(composer => composer.hasFocus());
    const inView = usable.filter(composer => {
      const rect = composer.element().getBoundingClientRect();
      return rect.bottom > 0 && rect.top < window.innerHeight;
    });
    const target = focused ?? inView[inView.length - 1] ?? usable[usable.length - 1];
    event.preventDefault();
    if (!focused && !inView.includes(target)) {
      target.element()?.scrollIntoView({block: 'nearest', behavior: 'smooth'});
    }
    this.zone.run(() => target.toggle());
  }

}
