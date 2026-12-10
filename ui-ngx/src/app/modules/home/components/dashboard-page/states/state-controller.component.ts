// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { IStateControllerComponent, StateControllerState } from '@home/components/dashboard-page/states/state-controller.models';
import { IDashboardController } from '../dashboard-page.models';
import { DashboardState } from '@app/shared/models/dashboard.models';
import { Observable, Subject, Subscription } from 'rxjs';
import { NgZone, OnDestroy, OnInit, Directive } from '@angular/core';
import { ActivatedRoute, Params, Router } from '@angular/router';
import { StatesControllerService } from '@home/components/dashboard-page/states/states-controller.service';
import { EntityId } from '@app/shared/models/id/entity-id';
import { StateObject, StateParams } from '@app/core/api/widget-api.models';
import { DashboardUtilsService } from '@core/services/dashboard-utils.service';
import { WindowMessage } from '@shared/models/window-message.model';
import { UtilsService } from '@core/services/utils.service';

// @dynamic
@Directive()
export abstract class StateControllerComponent implements IStateControllerComponent, OnInit, OnDestroy {

  private stateChangedSubject = new Subject<string>();
  protected stateIdSubject = new Subject<string>();
  stateObject: StateControllerState = [];
  dashboardCtrl: IDashboardController;
  preservedState: any;

  stateControllerInstanceId: string;

  isMobileValue: boolean;
  set isMobile(val: boolean) {
    if (this.isMobileValue !== val) {
      this.isMobileValue = val;
      if (this.inited) {
        this.onMobileChanged();
      }
    }
  }
  get isMobile(): boolean {
    return this.isMobileValue;
  }

  stateValue: string;
  set state(val: string) {
    if (this.stateValue !== val) {
      this.stateValue = val;
      if (this.inited) {
        this.onStateIdChanged();
      }
    }
  }
  get state(): string {
    return this.stateValue;
  }

  dashboardIdValue: string;
  set dashboardId(val: string) {
    if (this.dashboardIdValue !== val) {
      this.dashboardIdValue = val;
/*      if (this.inited) {
        this.currentState = this.route.snapshot.queryParamMap.get('state');
        this.init();
      }*/
    }
  }
  get dashboardId(): string {
    return this.dashboardIdValue;
  }

  statesValue: { [id: string]: DashboardState };
  set states(val: { [id: string]: DashboardState }) {
    if (this.statesValue !== val) {
      this.statesValue = val;
      if (this.inited) {
        this.onStatesChanged();
      }
    }
  }
  get states(): { [id: string]: DashboardState } {
    return this.statesValue;
  }

  public replaceStates(states: { [id: string]: DashboardState }) {
    this.statesValue = states;
  }

  currentState: string;

  syncStateWithQueryParam: boolean;

  private rxSubscriptions = new Array<Subscription>();

  private inited = false;

  protected constructor(protected router: Router,
                        protected route: ActivatedRoute,
                        protected utils: UtilsService,
                        protected window: Window,
                        protected ngZone: NgZone,
                        protected statesControllerService: StatesControllerService,
                        protected dashboardUtils: DashboardUtilsService) {
  }

  ngOnInit(): void {
    if (this.syncStateWithQueryParam) {
      this.rxSubscriptions.push(this.route.queryParamMap.subscribe((paramMap) => {
        const dashboardId = this.route.snapshot.params.dashboardId || '';
        if (this.dashboardId === dashboardId) {
          const newState = this.decodeStateParam(paramMap.get('state'));
          if (this.currentState !== newState) {
            this.currentState = newState;
            this.stateChangedSubject.next(this.currentState);
            if (this.inited) {
              this.onStateChanged();
            }
          }
        }
      }));
    }
    this.init();
    this.inited = true;
  }

  ngOnDestroy(): void {
    this.rxSubscriptions.forEach((subscription) => {
      subscription.unsubscribe();
    });
    this.rxSubscriptions.length = 0;
    this.stateIdSubject.complete();
    this.stateChangedSubject.complete();
  }

  protected normalizeStateObject(stateObject: StateControllerState): StateControllerState {
    const result = (stateObject || []).filter((stateObj) => stateObj.id && this.states[stateObj.id]);
    if (!result.length) {
      result.push({ id: this.dashboardUtils.getRootStateId(this.states), params: {} });
    }
    return result;
  }

  protected normalizeIncomingStateObject(stateObject: StateControllerState): StateControllerState {
    const result = Array.isArray(stateObject) ? [...stateObject] : [];
    if (result.length && (!result[0]?.id || !this.states[result[0].id])) {
      result[0] = { ...result[0], id: this.dashboardUtils.getRootStateId(this.states) };
    }
    return this.normalizeStateObject(result);
  }

  protected updateStateParam(newState: string, replaceCurrentHistoryUrl = false) {
    this.currentState = newState;
    if (this.syncStateWithQueryParam) {
      const state = this.currentState ? encodeURIComponent(this.currentState) : this.currentState;
      const queryParams: Params = {state};
      this.ngZone.run(() => {
        this.router.navigate(
          [],
          {
            relativeTo: this.route,
            queryParams,
            queryParamsHandling: 'merge',
            replaceUrl: replaceCurrentHistoryUrl
          });
      });
    }
    if (this.utils.stateSelectView) {
      const message: WindowMessage = {
        type: 'dashboardStateSelected',
        data: this.currentState
      };
      this.window.parent.postMessage(JSON.stringify(message), '*');
    }
    this.stateChangedSubject.next(this.currentState);
  }

  public stateChanged(): Observable<string> {
    return this.stateChangedSubject.asObservable();
  }

  public stateId(): Observable<string> {
    return this.stateIdSubject.asObservable();
  }

  public openRightLayout(): void {
    this.dashboardCtrl.openRightLayout();
  }

  public preserveState() {
    this.statesControllerService.preserveStateControllerState(this.stateControllerInstanceId, this.stateObject);
  }

  public cleanupPreservedStates() {
    this.statesControllerService.cleanupPreservedStates();
  }

  public reInit() {
    this.preservedState = null;
    this.currentState = this.decodeStateParam(this.route.snapshot.queryParamMap.get('state'));
    this.stateChangedSubject.next(this.currentState);
    this.init();
  }

  private decodeStateParam(stateURI: string): string{
    return stateURI !== null ? decodeURIComponent(stateURI) : null;
  }

  public abstract init();

  protected abstract onMobileChanged();

  protected abstract onStateIdChanged();

  protected abstract onStatesChanged();

  protected abstract onStateChanged();

  protected abstract stateControllerId(): string;

  public abstract getEntityId(entityParamName: string): EntityId;

  public abstract getStateId(): string;

  public abstract getStateIdAtIndex(index: number): string;

  public abstract getStateIndex(): number;

  public abstract getStateParams(): StateParams;

  public abstract getStateParamsByStateId(stateId: string): StateParams;

  public abstract navigatePrevState(index: number, params?: StateParams): void;

  public abstract openState(id: string, params?: StateParams, openRightLayout?: boolean): void;

  public abstract pushAndOpenState(states: Array<StateObject>, openRightLayout?: boolean): void;

  public abstract resetState(): void;

  public abstract updateState(id?: string, params?: StateParams, openRightLayout?: boolean): void;

  public abstract getCurrentStateName(): string;

}
