// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { BrowserModule } from '@angular/platform-browser';
import { BrowserAnimationsModule } from '@angular/platform-browser/animations';
import { NgModule } from '@angular/core';

import { AppRoutingModule } from './app-routing.module';
import { CoreModule } from '@core/core.module';
import { LoginModule } from '@modules/login/login.module';
import { HomeModule } from '@home/home.module';

import { AppComponent } from './app.component';
import { AppUpdateBannerComponent } from './app-update-banner.component';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';
import { DashboardRoutingModule } from '@modules/dashboard/dashboard-routing.module';
import { RouterModule, Routes } from '@angular/router';
import { SignupModule } from '@modules/signup/signup.module';
import { EmptyPageModule } from '@modules/empty-page/empty-page.module';

import { DefaultUrlSerializer, UrlSerializer, UrlTree } from '@angular/router';
import { ActionModule } from '@modules/action/action.module';
import { SetupModule } from '@modules/setup/setup.module';

export default class TbUrlSerializer implements UrlSerializer {
  private _defaultUrlSerializer: DefaultUrlSerializer = new DefaultUrlSerializer();

  parse(url: string): UrlTree {
    // Encode parentheses
    url = url.replace(/\(/g, '%28').replace(/\)/g, '%29');
    // Use the default serializer.
    return this._defaultUrlSerializer.parse(url)
  }

  serialize(tree: UrlTree): string {
    return this._defaultUrlSerializer.serialize(tree).replace(/%28/g, '(').replace(/%29/g, ')');
  }
}

const routes: Routes = [
  { path: '**',
    redirectTo: 'home'
  }
];

@NgModule({
  imports: [
    RouterModule.forChild(routes)],
  exports: [RouterModule]
})
export class PageNotFoundRoutingModule { }


@NgModule({
  declarations: [
    AppComponent,
    AppUpdateBannerComponent
  ],
  imports: [
    BrowserModule,
    BrowserAnimationsModule,
    MatButtonModule,
    MatIconModule,
    TranslateModule,
    AppRoutingModule,
    CoreModule,
    SetupModule,
    LoginModule,
    SignupModule,
    HomeModule,
    DashboardRoutingModule,
    EmptyPageModule,
    ActionModule,
    PageNotFoundRoutingModule
  ],
  providers: [
    { provide: UrlSerializer, useClass: TbUrlSerializer }
  ],
  bootstrap: [AppComponent]
})
export class AppModule { }
