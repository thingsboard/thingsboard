// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Injectable } from '@angular/core';
import { Store } from '@ngrx/store';
import { BehaviorSubject, defer, forkJoin, Observable, of } from 'rxjs';
import { catchError, finalize, map, mergeMap, shareReplay, tap } from 'rxjs/operators';
import { AppState } from '@core/core.state';
import { getCurrentAuthUser } from '@core/auth/auth.selectors';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { VariableService } from '@core/http/variable.service';
import { Authority } from '@shared/models/authority.enum';
import { Operation, Resource } from '@shared/models/security.models';
import { Dashboard } from '@shared/models/dashboard.models';
import { Widget } from '@shared/models/widget.models';
import {
  collectVariableNames,
  ResolvedVariables,
  resolveVariables,
  Variable,
  VARIABLE_VALUES_MAX_NAMES,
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
 *  - When a dashboard is opened, every user (tenant administrators included) loads the values of the names its saved
 *    widget settings use (GET /api/dashboard/{dashboardId}/variables/values).
 *  - Names that are not known after that (unsaved placeholders in dashboard edit mode, widget editor and previews) are
 *    loaded by name (GET /api/variables/values?names=...) by tenant administrators with READ permission on VARIABLE.
 *    For other users they stay unresolved.
 */
@Injectable({
  providedIn: 'root'
})
export class DashboardVariablesService {

  private values: VariableValues = {};
  /** Names whose value, or absence, has been loaded. */
  private knownNames = new Set<string>();
  private versionValue = 0;
  private versionSubject = new BehaviorSubject<number>(0);

  private userId: string = null;
  /** Incremented by {@link invalidate}, so loads started before it don't apply their now stale results. */
  private generation = 0;
  private dashboardLoads = new Map<string, Observable<void>>();
  private nameLoads = new Map<string, Observable<void>>();
  private inflightLoads = new Set<Observable<void>>();

  readonly version$ = this.versionSubject.asObservable();

  constructor(private variableService: VariableService,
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
    this.dashboardLoads.set(dashboardId, this.load(this.variableService.getDashboardVariableValues(dashboardId,
      {ignoreLoading: true, ignoreErrors: true}), names));
  }

  /**
   * Returns an observable that completes once the values for all placeholders used in the given settings are
   * available (or are known to be missing). Completes immediately if settings have no placeholders.
   *
   * Always waits for loads already in flight first, so a forced reload (e.g. when a dashboard is reopened after a
   * variable changed) is never skipped in favour of values known from before.
   */
  whenReady(settings: any): Observable<void> {
    return defer(() => {
      this.checkUser();
      const names = collectVariableNames(settings);
      if (!names.size) {
        return of(null);
      }
      const inflight = Array.from(this.inflightLoads);
      const inflight$ = inflight.length ? forkJoin(inflight).pipe(map(() => null as void)) : of(null as void);
      return inflight$.pipe(mergeMap(() => this.loadUnknownNames(names)));
    });
  }

  /**
   * Returns settings with known placeholders replaced. The source object is never mutated.
   */
  resolve<T>(settings: T): ResolvedVariables<T> {
    return resolveVariables(settings, this.values);
  }

  /**
   * Saves the variable and updates its value for open and cached dashboards. Every save in the app goes through here.
   */
  saveVariable(variable: Variable): Observable<Variable> {
    return this.variableService.saveVariable(variable).pipe(
      tap(saved => this.variableChanged(saved.name, saved.value))
    );
  }

  /**
   * Deletes the variable and drops its value for open and cached dashboards. Every delete in the app goes through here.
   */
  deleteVariable(variableId: string): Observable<void> {
    return this.variableService.getVariable(variableId).pipe(
      mergeMap(variable => this.variableService.deleteVariable(variableId).pipe(
        tap(() => this.variableChanged(variable.name, null))
      ))
    );
  }

  /**
   * Updates one value after the variable was saved (value is a string) or deleted (value is null) in this browser,
   * so open and cached dashboards pick up the change without reloading every value.
   */
  private variableChanged(name: string, value: string | null): void {
    const newValues: VariableValues = {...this.values};
    if (typeof value === 'string') {
      newValues[name] = value;
    } else {
      delete newValues[name];
    }
    this.knownNames.add(name);
    this.setValues(newValues);
  }

  /**
   * Drops all loaded values and loads, e.g. when the user changes.
   */
  invalidate(): void {
    this.generation++;
    this.dashboardLoads.clear();
    this.nameLoads.clear();
    this.knownNames.clear();
    this.setValues({});
  }

  private loadUnknownNames(names: Set<string>): Observable<void> {
    const waits: Observable<void>[] = [];
    const toLoad: string[] = [];
    names.forEach(name => {
      if (this.knownNames.has(name)) {
        return;
      }
      const pending = this.nameLoads.get(name);
      if (pending) {
        waits.push(pending);
      } else {
        toLoad.push(name);
      }
    });
    if (toLoad.length && this.canReadValues()) {
      for (let i = 0; i < toLoad.length; i += VARIABLE_VALUES_MAX_NAMES) {
        const chunk = toLoad.slice(i, i + VARIABLE_VALUES_MAX_NAMES);
        const load$ = this.load(this.variableService.getVariableValues(chunk,
          {ignoreLoading: true, ignoreErrors: true}), new Set(chunk));
        chunk.forEach(name => this.nameLoads.set(name, load$));
        waits.push(load$);
      }
    }
    return waits.length ? forkJoin(waits).pipe(map(() => null as void)) : of(null as void);
  }

  /**
   * @param values$ request returning values
   * @param names names the loaded values are authoritative for
   */
  private load(values$: Observable<VariableValues>, names: Set<string>): Observable<void> {
    const generation = this.generation;
    const load$ = values$.pipe(
      catchError(() => of(null as VariableValues)),
      map(values => {
        if (values && generation === this.generation) {
          this.applyValues(values, names);
        }
        return null as void;
      }),
      shareReplay(1)
    );
    this.inflightLoads.add(load$);
    load$.pipe(
      finalize(() => {
        this.inflightLoads.delete(load$);
        names.forEach(name => {
          if (this.nameLoads.get(name) === load$) {
            this.nameLoads.delete(name);
          }
        });
      })
    ).subscribe();
    return load$;
  }

  private applyValues(values: VariableValues, names: Set<string>) {
    const newValues: VariableValues = {...this.values};
    names.forEach(name => {
      if (Object.prototype.hasOwnProperty.call(values, name) && typeof values[name] === 'string') {
        newValues[name] = values[name];
      } else {
        delete newValues[name];
      }
      this.knownNames.add(name);
    });
    this.setValues(newValues);
  }

  private setValues(newValues: VariableValues) {
    if (!this.equalValues(this.values, newValues)) {
      this.values = newValues;
      this.versionValue++;
      this.versionSubject.next(this.versionValue);
    }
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

  private canReadValues(): boolean {
    const authUser = getCurrentAuthUser(this.store);
    return authUser?.authority === Authority.TENANT_ADMIN &&
      this.userPermissionsService.hasGenericPermission(Resource.VARIABLE, Operation.READ);
  }

  private checkUser() {
    const userId = getCurrentAuthUser(this.store)?.userId ?? null;
    if (userId !== this.userId) {
      this.userId = userId;
      this.invalidate();
    }
  }
}
