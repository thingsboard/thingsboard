// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Store } from '@ngrx/store';
import { BehaviorSubject, defer, forkJoin, Observable, of } from 'rxjs';
import { catchError, finalize, map, shareReplay, tap } from 'rxjs/operators';
import { AppState } from '@core/core.state';
import { getCurrentAuthUser } from '@core/auth/auth.selectors';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { defaultHttpOptionsFromConfig } from '@core/http/http-utils';
import { Authority } from '@shared/models/authority.enum';
import { Operation, Resource } from '@shared/models/security.models';
import { Dashboard } from '@shared/models/dashboard.models';
import { Widget } from '@shared/models/widget.models';
import {
  collectVariableNames,
  ResolvedVariables,
  resolveVariables,
  VariableValues
} from '@shared/models/variable.models';

/**
 * Holds tenant variable values (name -> value) used to resolve ${tbvar:name} placeholders in widget settings
 * at render time.
 *
 * Variables are tenant-level, so the value of a name does not depend on the dashboard: values fetched for different
 * dashboards are merged into one map. A version counter is incremented every time the map changes, so consumers
 * (WidgetContext.settings) can cache resolved settings and rebuild them only when needed.
 *
 * Loading strategy:
 *  - Tenant administrators with READ permission on VARIABLE load all values (GET /api/variables/values).
 *    This also covers unsaved placeholders in dashboard edit mode, widget editor and previews.
 *  - Everybody else (customer users, public dashboard viewers) loads only the values used by the opened
 *    dashboard (GET /api/dashboard/{dashboardId}/variables), once per dashboard id.
 */
@Injectable({
  providedIn: 'root'
})
export class DashboardVariablesService {

  private values: VariableValues = {};
  private versionValue = 0;
  private versionSubject = new BehaviorSubject<number>(0);

  private userId: string = null;
  private dashboardLoads = new Map<string, Observable<void>>();
  private allValuesLoad: Observable<void> = null;
  private inflightLoads = new Set<Observable<void>>();

  readonly version$ = this.versionSubject.asObservable();

  constructor(private http: HttpClient,
              private store: Store<AppState>,
              private userPermissionsService: UserPermissionsService) {
  }

  get version(): number {
    return this.versionValue;
  }

  /**
   * Starts loading variable values required by the given dashboard. Must be called when a dashboard is
   * initialized, before its widgets are rendered. Widgets that use placeholders wait for the in-flight loads
   * via {@link whenReady}.
   *
   * @param dashboard dashboard being opened
   * @param force reload values even if they were already loaded for this dashboard (used for top level dashboards,
   *              embedded dashboards and dashboard states reuse already loaded values)
   */
  loadDashboardVariables(dashboard: Dashboard, force = false): void {
    this.checkUser();
    if (this.canReadAllValues()) {
      this.loadAllValues(force);
      return;
    }
    const dashboardId = dashboard?.id?.id;
    if (!dashboardId) {
      return;
    }
    if (!force && this.dashboardLoads.has(dashboardId)) {
      return;
    }
    const names = this.collectDashboardVariableNames(dashboard);
    if (!names.size) {
      this.dashboardLoads.set(dashboardId, of(null));
      return;
    }
    const load$ = this.http.get<VariableValues>(`/api/dashboard/${dashboardId}/variables`,
      defaultHttpOptionsFromConfig({ignoreLoading: true, ignoreErrors: true})).pipe(
      catchError(() => of(null as VariableValues)),
      tap(values => {
        if (values) {
          this.applyValues(values, names);
        }
      }),
      map(() => null as void),
      shareReplay(1)
    );
    this.dashboardLoads.set(dashboardId, load$);
    this.track(load$);
  }

  /**
   * Returns an observable that completes once the values for all placeholders used in the given settings are
   * available (or are known to be missing). Completes immediately if settings have no placeholders.
   */
  whenReady(settings: any): Observable<void> {
    return defer(() => {
      this.checkUser();
      const names = collectVariableNames(settings);
      if (!names.size || this.allKnown(names)) {
        return of(null);
      }
      const waits: Observable<void>[] = Array.from(this.inflightLoads);
      if (this.canReadAllValues() && !this.allValuesLoad) {
        waits.push(this.loadAllValues(false));
      }
      if (!waits.length) {
        return of(null);
      }
      return forkJoin(waits).pipe(map(() => null));
    });
  }

  /**
   * Returns settings with known placeholders replaced. The source object is never mutated.
   */
  resolve<T>(settings: T): ResolvedVariables<T> {
    return resolveVariables(settings, this.values);
  }

  /**
   * Drops all cached values, e.g. after a variable was created, changed or deleted.
   */
  invalidate(): void {
    this.dashboardLoads.clear();
    this.allValuesLoad = null;
  }

  private loadAllValues(force: boolean): Observable<void> {
    if (!force && this.allValuesLoad) {
      return this.allValuesLoad;
    }
    const load$ = this.http.get<VariableValues>('/api/variables/values',
      defaultHttpOptionsFromConfig({ignoreLoading: true, ignoreErrors: true})).pipe(
      catchError(() => of(null as VariableValues)),
      tap(values => {
        if (values) {
          this.applyValues(values);
        }
      }),
      map(() => null as void),
      shareReplay(1)
    );
    this.allValuesLoad = load$;
    this.track(load$);
    return load$;
  }

  private track(load$: Observable<void>) {
    this.inflightLoads.add(load$);
    load$.pipe(
      finalize(() => this.inflightLoads.delete(load$))
    ).subscribe();
  }

  /**
   * @param values loaded values
   * @param names names the loaded values are authoritative for; when omitted values replace the whole map
   */
  private applyValues(values: VariableValues, names?: Set<string>) {
    const newValues: VariableValues = names ? {...this.values} : {};
    if (names) {
      names.forEach(name => {
        if (Object.prototype.hasOwnProperty.call(values, name) && typeof values[name] === 'string') {
          newValues[name] = values[name];
        } else {
          delete newValues[name];
        }
      });
    } else {
      Object.keys(values).forEach(name => {
        if (typeof values[name] === 'string') {
          newValues[name] = values[name];
        }
      });
    }
    if (!this.equalValues(this.values, newValues)) {
      this.values = newValues;
      this.versionValue++;
      this.versionSubject.next(this.versionValue);
    }
  }

  private allKnown(names: Set<string>): boolean {
    for (const name of names) {
      if (!Object.prototype.hasOwnProperty.call(this.values, name)) {
        return false;
      }
    }
    return true;
  }

  private equalValues(a: VariableValues, b: VariableValues): boolean {
    const aKeys = Object.keys(a);
    const bKeys = Object.keys(b);
    return aKeys.length === bKeys.length && aKeys.every(key => Object.prototype.hasOwnProperty.call(b, key) && a[key] === b[key]);
  }

  private collectDashboardVariableNames(dashboard: Dashboard): Set<string> {
    const names = new Set<string>();
    const widgets = dashboard?.configuration?.widgets;
    if (widgets) {
      const widgetList: Widget[] = Array.isArray(widgets) ? widgets : Object.values(widgets);
      widgetList.forEach(widget => collectVariableNames(widget?.config?.settings, names));
    }
    return names;
  }

  private canReadAllValues(): boolean {
    const authUser = getCurrentAuthUser(this.store);
    return authUser?.authority === Authority.TENANT_ADMIN &&
      this.userPermissionsService.hasGenericPermission(Resource.VARIABLE, Operation.READ);
  }

  private checkUser() {
    const userId = getCurrentAuthUser(this.store)?.userId ?? null;
    if (userId !== this.userId) {
      this.userId = userId;
      this.invalidate();
      if (Object.keys(this.values).length) {
        this.values = {};
        this.versionValue++;
        this.versionSubject.next(this.versionValue);
      }
    }
  }
}
