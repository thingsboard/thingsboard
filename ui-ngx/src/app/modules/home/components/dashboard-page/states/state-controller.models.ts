// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { IStateController, StateObject } from '@core/api/widget-api.models';
import { DashboardState } from '@shared/models/dashboard.models';

export declare type StateControllerState = StateObject[];

export interface IStateControllerComponent extends IStateController {
  stateControllerInstanceId: string;
  state: string;
  currentState: string;
  syncStateWithQueryParam: boolean;
  isMobile: boolean;
  states: {[id: string]: DashboardState };
  dashboardId: string;
  preservedState: any;
  init(): void;
  replaceStates(states: {[id: string]: DashboardState }): void;
}
