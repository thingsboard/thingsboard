// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { DOCUMENT, ErrorHandler, inject, Injectable, Injector, NgZone, signal } from '@angular/core';
import { Location } from '@angular/common';
import {
  ActivatedRoute,
  ChildrenOutletContexts,
  GuardsCheckEnd,
  NavigationEnd,
  NavigationError,
  Router
} from '@angular/router';
import { MatDialog } from '@angular/material/dialog';
import { defer, fromEvent, merge, Observable, of } from 'rxjs';
import { catchError, finalize, map, shareReplay, tap } from 'rxjs/operators';
import type { HasConfirmForm, HasDirtyFlag } from '@core/guards/confirm-on-exit.guard';
import { WINDOW } from '@core/services/window.service';
import { DashboardReportService } from '@core/http/dashboard-report.service';

// Webpack names the error; native dynamic import() rejects with a TypeError whose text differs per browser:
// Chromium, Firefox and Safari, in that order.
const CHUNK_LOAD_ERROR_MESSAGES = [
  /Loading chunk [\w-]+ failed/,
  /Failed to fetch dynamically imported module/,
  /error loading dynamically imported module/,
  /Importing a module script failed/
];

// The check ConfirmOnExitGuard makes. Kept here, not in the guard's file: CoreModule loads this file eagerly, and the
// guard's file would pull DialogService and the shared dialogs into it.
export const isComponentDirty = (component: Partial<HasConfirmForm & HasDirtyFlag>): boolean => {
  if (component?.confirmForm) {
    return !!component.confirmForm()?.dirty;
  }
  return !!component?.isDirty;
};

// Zone.js wraps an unhandled promise rejection; the router reports the original error inside NavigationError.
const unwrapError = (error: unknown): unknown =>
  error instanceof NavigationError ? error.error : (error as {rejection?: unknown})?.rejection ?? error;

export const isChunkLoadError = (error: unknown): boolean => {
  const cause = unwrapError(error) as Error;
  if (!cause || typeof cause !== 'object') {
    return false;
  }
  return cause.name === 'ChunkLoadError' ||
    CHUNK_LOAD_ERROR_MESSAGES.some(pattern => pattern.test(cause.message ?? ''));
};

// The build's identity: the src of its entry script, main-<hash>.js. The hash covers the names of the chunks main
// imports, and theirs, so a change anywhere in the build changes it.
const readBuildId = (document: Document): string | null => {
  const script = Array.from(document.querySelectorAll('script[type="module"][src]'))
    .find(element => /(^|\/)main(-\w+)?\.js$/.test(element.getAttribute('src')));
  return script?.getAttribute('src') ?? null;
};

// The path of a router URL: a navigation that only changes query params (dashboard states, table paging) or the
// fragment stays on the same page.
const urlPath = (url: string): string => url.split(/[?#]/)[0];

type BuildState = 'updated' | 'current' | 'unknown';

const CHECK_INTERVAL_MS = 60 * 1000;
const RETRY_INTERVAL_MS = 30 * 1000;
const RELOAD_KEY = 'tb_app_update_reload';
const RELOAD_GUARD_MS = 5 * 60 * 1000;

/**
 * Applies a new UI build to a tab opened before an upgrade, without costing the user unsaved work.
 *
 * The build is compared with the index.html on the server when the tab becomes visible or focused and after a
 * navigation, at most once per CHECK_INTERVAL_MS. Once it differs, the next navigation to another page loads that page
 * in full, unless something is being edited.
 *
 * A tab that has not noticed the upgrade fails to load the old build's lazy chunks, which are gone from the server.
 * The same check tells this from a network failure: if the build is unchanged, a failed navigation is retried once
 * and nothing else is done. If it changed, the navigation becomes a full page load, at most once per RELOAD_GUARD_MS;
 * while something is edited, or for a chunk that failed outside the router, the update banner is shown instead.
 *
 * A dashboard rendered for a report does none of this: it is loaded fresh for each report, and a reload would break
 * the rendering. A page in an iframe (iframe view menu items, widget editor preview, a dashboard embedded in another
 * site) reloads itself, but shows no banner: the page around it shows its own, or has no use for it.
 */
@Injectable({
  providedIn: 'root'
})
export class AppUpdateService {

  private router = inject(Router);
  private outletContexts = inject(ChildrenOutletContexts);
  private dialog = inject(MatDialog);
  private location = inject(Location);
  private zone = inject(NgZone);
  private document = inject(DOCUMENT);
  private window = inject(WINDOW) as Window;
  // Resolved when used: the report view is known only after AppComponent reads the URL, and the service would
  // otherwise be created before the app is.
  private injector = inject(Injector);

  private readonly bannerShown = signal(false);
  readonly bannerVisible = this.bannerShown.asReadonly();

  private readonly buildId = readBuildId(this.document);
  private readonly indexUrl = new URL('index.html', this.document.baseURI).href;
  private updateAvailable = false;
  private reloading = false;
  private lastCheck = Date.now();
  private check$: Observable<BuildState> | null = null;
  private lastRetry: {url: string; time: number} | null = null;
  private handledErrors = new WeakSet<object>();

  constructor() {
    this.router.events.subscribe((event) => {
      if (event instanceof GuardsCheckEnd && event.shouldActivate) {
        this.loadUpdateOnNavigation(event.urlAfterRedirects);
      } else if (event instanceof NavigationError) {
        this.handleNavigationError(event);
      } else if (event instanceof NavigationEnd) {
        if (this.readReloadMark()?.url === event.url) {
          this.writeReloadMark(null);
        }
        this.checkInBackground();
      }
    });
    this.zone.runOutsideAngular(() => {
      merge(
        fromEvent(this.document, 'visibilitychange'),
        fromEvent(this.window, 'focus')
      ).subscribe(() => this.checkInBackground());
    });
  }

  private handleNavigationError(navigationError: NavigationError): void {
    if (!isChunkLoadError(navigationError) || this.isReportView()) {
      return;
    }
    this.markHandled(navigationError.error);
    const url = navigationError.url;
    // Taken before the check answers as well: dialogs close on navigation, so their changes would be missed by then.
    const editing = this.hasUnsavedChanges();
    this.checkBuild().subscribe((state) => {
      if (state === 'updated') {
        if (!this.reloading && !editing && this.canReload()) {
          this.reloadAt(url);
        } else {
          this.showBanner();
        }
      } else if (state === 'current' && this.canRetry(url)) {
        this.lastRetry = {url, time: Date.now()};
        this.zone.run(() => this.router.navigateByUrl(url));
      }
      // 'unknown' (offline, server unreachable) or a repeated failure of an unchanged build: a network problem,
      // not an update. The error is logged like any other.
    });
  }

  handleError(error: unknown): void {
    const cause = unwrapError(error);
    if (isChunkLoadError(cause) && !this.handledErrors.has(cause as object) && !this.isReportView()) {
      this.markHandled(cause);
      this.checkBuild().subscribe((state) => {
        if (state === 'updated') {
          this.showBanner();
        }
      });
    }
  }

  reload(): void {
    this.reloading = true;
    this.window.location.reload();
  }

  dismissBanner(): void {
    this.bannerShown.set(false);
  }

  private showBanner(): void {
    if (!this.reloading && !this.isEmbedded()) {
      this.zone.run(() => this.bannerShown.set(true));
    }
  }

  private loadUpdateOnNavigation(url: string): void {
    const navigation = this.router.currentNavigation();
    if (!this.updateAvailable || this.reloading || !navigation || navigation.extras.skipLocationChange || this.isReportView() ||
      urlPath(url) === urlPath(this.router.url) || !this.canReload()) {
      return;
    }
    navigation.abort();
    this.reloadAt(url, !!navigation.extras.replaceUrl);
  }

  private canReload(): boolean {
    const mark = this.readReloadMark();
    return !(mark && Date.now() - mark.time < RELOAD_GUARD_MS) && !this.hasUnsavedChanges();
  }

  private reloadAt(url: string, replace = false): void {
    if (!this.writeReloadMark({url, time: Date.now()})) {
      // Without the mark a reload that does not help could repeat.
      this.showBanner();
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

  // Not UtilsService.iframeMode: it relies on window.frameElement, which is null in a cross-origin iframe.
  private isEmbedded(): boolean {
    try {
      return this.window.self !== this.window.top;
    } catch {
      return true;
    }
  }

  private isReportView(): boolean {
    return this.injector.get(DashboardReportService).reportView;
  }

  private canRetry(url: string): boolean {
    return !(this.lastRetry?.url === url && Date.now() - this.lastRetry.time < RETRY_INTERVAL_MS);
  }

  private checkInBackground(): void {
    if (this.updateAvailable || this.reloading || this.isReportView() || this.document.visibilityState !== 'visible' ||
      !this.window.navigator.onLine || Date.now() - this.lastCheck < CHECK_INTERVAL_MS) {
      return;
    }
    this.checkBuild().subscribe();
  }

  private checkBuild(): Observable<BuildState> {
    if (this.updateAvailable) {
      return of('updated');
    }
    if (!this.buildId) {
      return of('unknown');
    }
    if (!this.check$) {
      this.lastCheck = Date.now();
      this.check$ = defer(() => this.fetchBuildId()).pipe(
        map((buildId): BuildState => !buildId ? 'unknown' : buildId === this.buildId ? 'current' : 'updated'),
        catchError(() => of<BuildState>('unknown')),
        tap((state) => this.updateAvailable = state === 'updated'),
        finalize(() => this.check$ = null),
        shareReplay(1)
      );
    }
    return this.check$;
  }

  // fetch() and not HttpClient for its cache mode: 'no-cache' revalidates index.html even where a proxy lets it be cached.
  private async fetchBuildId(): Promise<string | null> {
    const response = await fetch(this.indexUrl, {cache: 'no-cache', credentials: 'same-origin'});
    if (!response.ok) {
      return null;
    }
    // A proxy's error or login page has no entry script: 'unknown', never 'updated'.
    return readBuildId(new DOMParser().parseFromString(await response.text(), 'text/html'));
  }

  // Edit state the confirm-on-exit guard knows about (routed components with confirmForm()/isDirty),
  // plus any open dialog, since dialog forms are not tracked anywhere else.
  private hasUnsavedChanges(): boolean {
    return this.dialog.openDialogs.length > 0 ||
      this.hasDirtyRoutedComponent(this.router.routerState.root, this.outletContexts);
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

  private markHandled(error: unknown): void {
    if (error && typeof error === 'object') {
      this.handledErrors.add(error);
    }
  }

  private readReloadMark(): {url: string; time: number} | null {
    try {
      return JSON.parse(this.window.sessionStorage.getItem(RELOAD_KEY));
    } catch {
      return null;
    }
  }

  private writeReloadMark(mark: {url: string; time: number} | null): boolean {
    try {
      if (mark) {
        this.window.sessionStorage.setItem(RELOAD_KEY, JSON.stringify(mark));
      } else {
        this.window.sessionStorage.removeItem(RELOAD_KEY);
      }
      return true;
    } catch {
      return false;
    }
  }
}

@Injectable()
export class AppUpdateErrorHandler extends ErrorHandler {

  private injector = inject(Injector);

  override handleError(error: unknown): void {
    super.handleError(error);
    if (isChunkLoadError(error)) {
      this.injector.get(AppUpdateService).handleError(error);
    }
  }
}
