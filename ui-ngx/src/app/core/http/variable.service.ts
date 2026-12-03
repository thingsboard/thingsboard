// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { PageLink } from '@shared/models/page/page-link';
import { defaultHttpOptionsFromConfig, RequestConfig } from '@core/http/http-utils';
import { Observable } from 'rxjs';
import { tap } from 'rxjs/operators';
import { PageData } from '@shared/models/page/page-data';
import { Variable, VariableValues } from '@shared/models/variable.models';
import { DashboardVariablesService } from '@core/services/dashboard-variables.service';

@Injectable({
  providedIn: 'root'
})
export class VariableService {

  constructor(
    private http: HttpClient,
    private dashboardVariablesService: DashboardVariablesService
  ) { }

  public getVariables(pageLink: PageLink, config?: RequestConfig): Observable<PageData<Variable>> {
    return this.http.get<PageData<Variable>>(`/api/variables${pageLink.toQuery()}`, defaultHttpOptionsFromConfig(config));
  }

  public getVariable(variableId: string, config?: RequestConfig): Observable<Variable> {
    return this.http.get<Variable>(`/api/variable/${variableId}`, defaultHttpOptionsFromConfig(config));
  }

  public saveVariable(variable: Variable, config?: RequestConfig): Observable<Variable> {
    return this.http.post<Variable>('/api/variable', variable, defaultHttpOptionsFromConfig(config)).pipe(
      tap(() => this.dashboardVariablesService.invalidate())
    );
  }

  public deleteVariable(variableId: string, config?: RequestConfig): Observable<void> {
    return this.http.delete<void>(`/api/variable/${variableId}`, defaultHttpOptionsFromConfig(config)).pipe(
      tap(() => this.dashboardVariablesService.invalidate())
    );
  }

  public getAllVariableValues(config?: RequestConfig): Observable<VariableValues> {
    return this.http.get<VariableValues>('/api/variables/values', defaultHttpOptionsFromConfig(config));
  }

  public getDashboardVariableValues(dashboardId: string, config?: RequestConfig): Observable<VariableValues> {
    return this.http.get<VariableValues>(`/api/dashboard/${dashboardId}/variables`, defaultHttpOptionsFromConfig(config));
  }
}
