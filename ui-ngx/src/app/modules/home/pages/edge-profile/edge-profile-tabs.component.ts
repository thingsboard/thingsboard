// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component } from '@angular/core';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { EntityTabsComponent } from '@home/components/entity/entity-tabs.component';
import { EdgeProfile } from '@shared/models/edge-profile.models';
import { Operation, Resource } from '@shared/models/security.models';

@Component({
  selector: 'tb-edge-profile-tabs',
  templateUrl: './edge-profile-tabs.component.html',
  standalone: false
})
export class EdgeProfileTabsComponent extends EntityTabsComponent<EdgeProfile> {

  resource = Resource;
  operation = Operation;

  constructor(protected store: Store<AppState>) {
    super(store);
  }}
