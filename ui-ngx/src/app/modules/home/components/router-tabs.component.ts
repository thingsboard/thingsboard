// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { Component, ComponentRef, OnInit, Type, ViewChild } from '@angular/core';
import { PageComponent } from '@shared/components/page.component';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { ActivatedRoute, NavigationEnd, Router } from '@angular/router';
import { MenuService } from '@core/services/menu.service';
import { distinctUntilChanged, filter, map, mergeMap, startWith, take } from 'rxjs/operators';
import { combineLatest, merge, Observable } from 'rxjs';
import { MenuSection, menuSectionMap } from '@core/services/menu.models';
import { ActiveComponentService } from '@core/services/active-component.service';
import { TbAnchorComponent } from '@shared/components/tb-anchor.component';
import { getCurrentAuthUser } from '@core/auth/auth.selectors';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { isDefined } from '@core/utils';

@Component({
    selector: 'tb-router-tabs',
    templateUrl: './router-tabs.component.html',
    styleUrls: ['./router-tabs.component.scss'],
    standalone: false
})
export class RouterTabsComponent extends PageComponent implements OnInit {

  readonly isRouterTabsComponent = true;

  @ViewChild('replaceComponentAnchor', {static: true}) replaceComponentAnchor: TbAnchorComponent;

  @ViewChild('tabsHeaderComponent', {static: true}) tabsHeaderComponentAnchor: TbAnchorComponent;

  tabsHeaderComponentRef: ComponentRef<any>;

  hideCurrentTabs = false;

  replaceUrl = false;

  tabs$: Observable<Array<MenuSection>>;

  replaceComponent: Type<any>;

  constructor(protected store: Store<AppState>,
              public activatedRoute: ActivatedRoute,
              public router: Router,
              private menuService: MenuService,
              private userPermissionsService: UserPermissionsService,
              private activeComponentService: ActiveComponentService) {
    super(store);
  }

  ngOnInit() {
    const viewContainerRef = this.replaceComponentAnchor.viewContainerRef;
    viewContainerRef.clear();
    if (this.activatedRoute.snapshot.data.replaceComponent) {
      this.replaceComponent = this.activatedRoute.snapshot.data.replaceComponent(this.store);
    }
    if (this.replaceComponent) {
      viewContainerRef.createComponent(this.replaceComponent);
    } else {
      if (this.activatedRoute.snapshot.data.useChildrenRoutesForTabs) {
        this.tabs$ = combineLatest([
          this.router.events.pipe(
            filter((event) => event instanceof NavigationEnd),
            startWith('')
          ),
          this.menuService.availableMenuLinks()
        ]).pipe(
          map(([, menuLinks]) => this.buildTabsForRoutes(this.activatedRoute, menuLinks))
        );
      } else {
        this.tabs$ = merge(this.menuService.menuSections(),
          this.router.events.pipe(
            filter((event) => event instanceof NavigationEnd),
            distinctUntilChanged())
        ).pipe(
          mergeMap(() => this.menuService.menuSections().pipe(take(1))),
          map((sections) => this.buildTabs(this.activatedRoute, sections))
        );
      }

      if (this.activatedRoute.snapshot.data.replaceUrl) {
        this.replaceUrl = true;
      }

      this.activatedRoute.data.subscribe(
        (data) => this.buildTabsHeaderComponent(data)
      );
    }
  }

  activeComponentChanged(activeComponent: any) {
    this.activeComponentService.setCurrentActiveComponent(activeComponent);
    let snapshot = this.router.routerState.snapshot.root;
    this.hideCurrentTabs = false;
    let found = false;
    while (snapshot.children.length) {
      if (snapshot.component && snapshot.component === RouterTabsComponent) {
        if (this.activatedRoute.snapshot === snapshot) {
          found = true;
        } else if (found) {
          this.hideCurrentTabs = true;
          break;
        }
      }
      snapshot = snapshot.children[0];
    }
  }

  private getSectionPath(activatedRoute: ActivatedRoute): string {
    return '/' + activatedRoute.pathFromRoot.map(r => r.snapshot.url)
      .filter(f => !!f[0]).map(f => f.map(f1 => f1.path).join('/')).join('/');
  }

  private buildTabs(activatedRoute: ActivatedRoute, sections: MenuSection[]): Array<MenuSection> {
    const sectionPath = this.getSectionPath(activatedRoute);
    const found = this.findRootSection(sections, sectionPath);
    if (found) {
      const rootPath = sectionPath.substring(0, sectionPath.length - found.path.length);
      const isRoot = rootPath === '';
      const tabs: Array<MenuSection> = found ? found.pages.filter(page => !page.rootOnly || isRoot) : [];
      return tabs.map((tab) => ({...tab, path: rootPath + tab.path}));
    }
    return [];
  }

  private buildTabsForRoutes(activatedRoute: ActivatedRoute, menuLinks: Array<MenuSection>): Array<MenuSection> {
    const sectionPath = this.getSectionPath(activatedRoute);
    const authority = getCurrentAuthUser(this.store).authority;
    const children = activatedRoute.routeConfig.children.filter(page => {
      if (page.path === '') {
        return false;
      }
      if (page.data?.auth && !page.data.auth.includes(authority)) {
        return false;
      }
      // same contract as AuthGuard's data.canActivate: a tab the user may not open is not shown
      if (isDefined(page.data?.canActivate) && !page.data.canActivate(this.userPermissionsService)) {
        return false;
      }
      return !page.data?.requiredMenuLink || menuLinks.some(link => link.id === page.data.requiredMenuLink);
    });
    if (children.length) {
      return children.map(tab => {
        const breadcrumb = tab.data?.breadcrumb;
        const section = breadcrumb?.menuId ? menuSectionMap.get(breadcrumb.menuId) : null;
        return {
          id: tab.component?.name ?? tab.path,
          type: 'link',
          name: section?.name ?? breadcrumb?.label ?? '',
          icon: section?.icon ?? breadcrumb?.icon ?? '',
          outlinedIcon: section?.outlinedIcon ?? breadcrumb?.icon ?? '',
          path: `${sectionPath}/${tab.path}`
        };
      });
    }
    return [];
  }

  private findRootSection(sections: MenuSection[], sectionPath: string): MenuSection {
    for (const section of sections) {
      if (sectionPath.endsWith(section.path)) {
        return section;
      }
      if (section.pages?.length) {
        const found = this.findRootSection(section.pages, sectionPath);
        if (found) {
          return found;
        }
      }
    }
    return null;
  }

  private buildTabsHeaderComponent(snapshotData: any) {
    const viewContainerRef = this.tabsHeaderComponentAnchor.viewContainerRef;
    if (this.tabsHeaderComponentRef) {
      this.tabsHeaderComponentRef.destroy();
      this.tabsHeaderComponentRef = null;
      viewContainerRef.clear();
    }
    const tabsHeaderComponentType: Type<any> = snapshotData.routerTabsHeaderComponent;
    if (tabsHeaderComponentType) {
      this.tabsHeaderComponentRef = viewContainerRef.createComponent(tabsHeaderComponentType, {index: 0});
    }
  }

}
