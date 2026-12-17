// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { DOCUMENT, inject, Injectable, Injector, NgZone } from '@angular/core';
import { Location } from '@angular/common';
import {
  ActivatedRoute,
  ChildrenOutletContexts,
  GuardsCheckEnd,
  NavigationError,
  Router
} from '@angular/router';
import { TranslateService } from '@ngx-translate/core';
import { fromEvent, merge } from 'rxjs';
import type { HasConfirmForm, HasDirtyFlag } from '@core/guards/confirm-on-exit.guard';
import { WINDOW } from '@core/services/window.service';
import { DashboardReportService } from '@core/http/dashboard-report.service';
import { ToastNotificationService } from '@core/services/toast-notification.service';

// A failed import() is a TypeError worded per browser: Chromium, Firefox, Safari.
const CHUNK_LOAD_ERROR =
  /Failed to fetch dynamically imported module|error loading dynamically imported module|Importing a module script failed/;

// The check ConfirmOnExitGuard makes. Kept here: the guard's file would pull DialogService into the eager bundle.
export const isComponentDirty = (component: Partial<HasConfirmForm & HasDirtyFlag>): boolean => {
  if (component?.confirmForm) {
    return !!component.confirmForm()?.dirty;
  }
  return !!component?.isDirty;
};

// main-<hash>.js changes whenever any chunk changes.
const readBuildId = (document: Document): string | null => {
  const script = Array.from(document.querySelectorAll('script[type="module"][src]'))
    .find(element => /(^|\/)main(-\w+)?\.js$/.test(element.getAttribute('src')));
  return script?.getAttribute('src') ?? null;
};

// A change of query params (dashboard states, table paging) or fragment stays on the same page.
const urlPath = (url: string): string => url.split(/[?#]/)[0];

type BuildState = 'updated' | 'current' | 'unknown';

const CHECK_INTERVAL_MS = 60 * 1000;
const RELOAD_KEY = 'tb_app_update_reload';
const RELOAD_GUARD_MS = 5 * 60 * 1000;

/**
 * Moves a tab opened before an upgrade to the new UI build: on the next page change once the update is noticed, or
 * when a page fails to load a chunk the upgrade removed. Nothing is reloaded while something is being edited.
 */
@Injectable({
  providedIn: 'root'
})
export class AppUpdateService {

  private router = inject(Router);
  private outletContexts = inject(ChildrenOutletContexts);
  private location = inject(Location);
  private zone = inject(NgZone);
  private document = inject(DOCUMENT);
  private window = inject(WINDOW) as Window;
  private toast = inject(ToastNotificationService);
  private translate = inject(TranslateService);
  // Resolved when used: the report view is known only after AppComponent reads the URL.
  private injector = inject(Injector);

  private readonly buildId = readBuildId(this.document);
  private readonly indexUrl = new URL('index.html', this.document.baseURI).href;
  private updateAvailable = false;
  private reloading = false;
  private lastCheck = Date.now();
  private check: Promise<BuildState> | null = null;

  constructor() {
    this.router.events.subscribe((event) => {
      if (event instanceof GuardsCheckEnd && event.shouldActivate) {
        this.loadUpdateOnNavigation(event.urlAfterRedirects);
      } else if (event instanceof NavigationError) {
        this.handleNavigationError(event);
      }
    });
    this.zone.runOutsideAngular(() => {
      merge(
        fromEvent(this.document, 'visibilitychange'),
        fromEvent(this.window, 'focus')
      ).subscribe(() => this.checkInBackground());
    });
  }

  private loadUpdateOnNavigation(url: string): void {
    const navigation = this.router.currentNavigation();
    // Navigation state (IoT Hub deep links, log viewer) would not survive a full load.
    if (!this.updateAvailable || this.reloading || !navigation || navigation.extras.skipLocationChange ||
      navigation.extras.state || this.isReportView() || urlPath(url) === urlPath(this.router.url) || !this.canReload()) {
      return;
    }
    navigation.abort();
    // Back/forward navigations come with replaceUrl, so the history is not extended.
    this.reloadAt(url, !!navigation.extras.replaceUrl);
  }

  // A lazy page failed: if the build changed, its chunks are gone from the server.
  private async handleNavigationError({error, url}: NavigationError): Promise<void> {
    if (!CHUNK_LOAD_ERROR.test((error as Error)?.message ?? '') || this.isReportView()) {
      return;
    }
    // Back/forward has already moved the history entry.
    const replace = !!this.router.currentNavigation()?.extras.replaceUrl;
    // Offline or the same build: a network problem, left to the user.
    if (await this.checkBuild() !== 'updated' || this.reloading) {
      return;
    }
    if (this.canReload()) {
      this.reloadAt(url, replace);
    } else {
      this.showUpdateToast();
    }
  }

  // No reload action: a click without reading would drop the unsaved changes.
  private showUpdateToast(): void {
    this.zone.run(() => this.toast.dispatchNotification({
      message: this.translate.instant('common.new-version-save-changes'),
      type: 'warn'
    }));
  }

  // At most one automatic reload per RELOAD_GUARD_MS, so a reload that does not help never loops.
  private canReload(): boolean {
    let lastReload = 0;
    try {
      lastReload = Number(this.window.sessionStorage.getItem(RELOAD_KEY)) || 0;
    } catch {
      return false;
    }
    return Date.now() - lastReload >= RELOAD_GUARD_MS && !this.hasUnsavedChanges();
  }

  private reloadAt(url: string, replace = false): void {
    try {
      this.window.sessionStorage.setItem(RELOAD_KEY, String(Date.now()));
    } catch {
      this.showUpdateToast();
      return;
    }
    this.reloading = true;
    const href = this.location.prepareExternalUrl(url);
    if (replace) {
      this.window.location.replace(href);
    } else {
      this.window.location.assign(href);
    }
  }

  private isReportView(): boolean {
    return this.injector.get(DashboardReportService).reportView;
  }

  private checkInBackground(): void {
    if (this.updateAvailable || this.reloading || this.isReportView() || this.document.visibilityState !== 'visible' ||
      Date.now() - this.lastCheck < CHECK_INTERVAL_MS) {
      return;
    }
    this.checkBuild();
  }

  // One request at a time; callers that come while it runs share its answer.
  private checkBuild(): Promise<BuildState> {
    if (this.updateAvailable) {
      return Promise.resolve('updated');
    }
    if (!this.check) {
      this.lastCheck = Date.now();
      this.check = this.fetchBuildState().finally(() => this.check = null);
    }
    return this.check;
  }

  // fetch() for its cache mode: 'no-cache' revalidates index.html even where a proxy lets it be cached.
  private async fetchBuildState(): Promise<BuildState> {
    try {
      const response = await fetch(this.indexUrl, {cache: 'no-cache', credentials: 'same-origin'});
      // A proxy's error or login page has no entry script: 'unknown', never 'updated'.
      const buildId = response.ok ? readBuildId(new DOMParser().parseFromString(await response.text(), 'text/html')) : null;
      if (!buildId || !this.buildId) {
        return 'unknown';
      }
      this.updateAvailable = buildId !== this.buildId;
      return this.updateAvailable ? 'updated' : 'current';
    } catch {
      return 'unknown';
    }
  }

  // The routed components ConfirmOnExitGuard asks about. A failed chunk stops the navigation before the guard runs.
  private hasUnsavedChanges(): boolean {
    return this.hasDirtyRoutedComponent(this.router.routerState.root, this.outletContexts);
  }

  private hasDirtyRoutedComponent(route: ActivatedRoute, contexts: ChildrenOutletContexts | null): boolean {
    return route.children.some(child => {
      if (!child.component) {
        // Componentless routes render their children into the parent's outlets.
        return this.hasDirtyRoutedComponent(child, contexts);
      }
      const context = contexts?.getContext(child.outlet);
      const component = context?.outlet?.isActivated ? context.outlet.component : null;
      return isComponentDirty(component) || this.hasDirtyRoutedComponent(child, context?.children ?? null);
    });
  }
}
