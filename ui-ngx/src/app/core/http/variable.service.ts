// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { PageLink } from '@shared/models/page/page-link';
import { defaultHttpOptionsFromConfig, RequestConfig } from '@core/http/http-utils';
import { Observable } from 'rxjs';
import { PageData } from '@shared/models/page/page-data';
import { Variable, VariableValues } from '@shared/models/variable.models';

@Injectable({
  providedIn: 'root'
})
export class VariableService {

  constructor(
    private http: HttpClient
  ) { }

  public getVariables(pageLink: PageLink, config?: RequestConfig): Observable<PageData<Variable>> {
    return this.http.get<PageData<Variable>>(`/api/variables${pageLink.toQuery()}`, defaultHttpOptionsFromConfig(config));
  }

  public getVariable(variableId: string, config?: RequestConfig): Observable<Variable> {
    return this.http.get<Variable>(`/api/variable/${variableId}`, defaultHttpOptionsFromConfig(config));
  }

  public saveVariable(variable: Variable, config?: RequestConfig): Observable<Variable> {
    return this.http.post<Variable>('/api/variable', variable, defaultHttpOptionsFromConfig(config));
  }

  public deleteVariable(variableId: string, config?: RequestConfig): Observable<void> {
    return this.http.delete<void>(`/api/variable/${variableId}`, defaultHttpOptionsFromConfig(config));
  }

  /**
   * Values of the given variables, keyed by name. Names of variables that don't exist are left out.
   * At most VARIABLE_VALUES_MAX_NAMES names per request.
   */
  public getVariableValues(names: string[], config?: RequestConfig): Observable<VariableValues> {
    const query = names.map(name => encodeURIComponent(name)).join(',');
    return this.http.get<VariableValues>(`/api/variables/values?names=${query}`, defaultHttpOptionsFromConfig(config));
  }

  /**
   * Values of the variables referenced from the widget settings of the dashboard, keyed by name.
   */
  public getDashboardVariableValues(dashboardId: string, config?: RequestConfig): Observable<VariableValues> {
    return this.http.get<VariableValues>(`/api/dashboard/${dashboardId}/variables/values`, defaultHttpOptionsFromConfig(config));
  }
}
