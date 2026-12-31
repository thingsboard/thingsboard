// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { Injectable } from '@angular/core';
import { BehaviorSubject, merge, shareReplay, Subject, Subscription } from 'rxjs';
import { BreadCrumb, BreadCrumbConfig } from '@shared/components/breadcrumb';
import { ActivatedRoute, ActivatedRouteSnapshot, NavigationEnd, Router } from '@angular/router';
import { TranslateService } from '@ngx-translate/core';
import { MenuService } from '@core/services/menu.service';
import { distinctUntilChanged, filter, first, map, switchMap } from 'rxjs/operators';
import { MenuId, MenuSection, menuSectionMap } from '@core/services/menu.models';
import { guid } from '@core/utils';
import { ActiveComponentService } from '@core/services/active-component.service';
import { UtilsService } from '@core/services/utils.service';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { getCurrentAuthUser } from '@core/auth/auth.selectors';

@Injectable({
  providedIn: 'root'
})
export class BreadcrumbService {

  private updateBreadcrumbsSubscription: Subscription = null;
  private breadcrumbsSubject: Subject<Array<BreadCrumb>> = new BehaviorSubject<Array<BreadCrumb>>([]);
  private activeComponent: any;

  get breadcrumbs$() {
    return this.breadcrumbsSubject.asObservable().pipe(shareReplay(1));
  }

  get lastBreadcrumb$() {
    return this.breadcrumbs$.pipe<BreadCrumb>(
      map( (breadcrumbs: BreadCrumb[]) => breadcrumbs.length ? breadcrumbs[breadcrumbs.length - 1] : null)
    );
  }

  constructor(private router: Router,
              private store: Store<AppState>,
              private activatedRoute: ActivatedRoute,
              private translate: TranslateService,
              private menuService: MenuService,
              private activeComponentService: ActiveComponentService,
              private utils: UtilsService) {

    merge(this.router.events.pipe(
      filter((event) => event instanceof NavigationEnd ),
      distinctUntilChanged()), this.menuService.availableMenuSections()).pipe(
      switchMap(() => this.menuService.availableMenuSections().pipe(first())),
      map( (sections: MenuSection[]) => this.currentBreadcrumbs(sections) )
    ).subscribe((breadcrumbs: BreadCrumb[]) => this.breadcrumbsSubject.next(breadcrumbs) );

    this.activeComponentService.onActiveComponentChanged().subscribe(comp => this.setActiveComponent(comp));
  }

  private setActiveComponent(activeComponent: any) {
    if (this.updateBreadcrumbsSubscription) {
      this.updateBreadcrumbsSubscription.unsubscribe();
      this.updateBreadcrumbsSubscription = null;
    }
    this.activeComponent = activeComponent;
    if (this.activeComponent) {
      if (this.activeComponent.updateBreadcrumbs) {
        this.updateBreadcrumbsSubscription = this.activeComponent.updateBreadcrumbs.subscribe(() => {
          this.menuService.availableMenuSections().pipe(first()).subscribe((sections: MenuSection[]) => {
            const breadcrumbs = this.currentBreadcrumbs(sections);
            this.breadcrumbsSubject.next(breadcrumbs);
          });
        });
      }
    }
  }

  private currentBreadcrumbs(availableMenuSections: MenuSection[]): BreadCrumb[] {
    const route = this.activatedRoute.snapshot;
    return this.withMenuSection(this.buildBreadCrumbs(route, availableMenuSections), route);
  }

  private buildBreadCrumbs(route: ActivatedRouteSnapshot, availableMenuSections: MenuSection[],
                           breadcrumbs: Array<BreadCrumb> = [],
                           lastChild?: ActivatedRouteSnapshot): Array<BreadCrumb> {
    if (!lastChild) {
      lastChild = this.lastChild(route);
    }
    let newBreadcrumbs = breadcrumbs;
    if (route.routeConfig && route.routeConfig.data) {
      const breadcrumbConfig = route.routeConfig.data.breadcrumb as BreadCrumbConfig<any>;
      if (breadcrumbConfig && !breadcrumbConfig.skip) {
        let label: string;
        let customTranslate: boolean;
        let labelFunction: () => string;
        let link: any[] | string;
        let queryParams: {[k: string]: any};
        let customSection: MenuSection = null;
        if (breadcrumbConfig.custom || breadcrumbConfig.customChild) {
          customSection = breadcrumbConfig.customChild ? this.menuService.getCurrentCustomChildSection()
            : this.menuService.getCurrentCustomSection();
        }
        if (customSection) {
          label = customSection.name;
          customTranslate = true;
          ({path: link, queryParams} = this.landingPage(customSection));
        } else {
          let section: MenuSection = null;
          const menuId = this.menuIdOf(breadcrumbConfig);
          if (menuId) {
            section = availableMenuSections.find(menu => menu.id === menuId);
            if (!section) {
              section = menuSectionMap.get(menuId);
            }
          }
          label = section?.name || breadcrumbConfig.label || 'home.home';
          customTranslate = section?.customTranslate || false;
          if (breadcrumbConfig.labelFunction) {
            labelFunction = () => {
              if (this.activeComponent) {
                try {
                  return breadcrumbConfig.labelFunction(route, this.translate, this.activeComponent, lastChild.data, this.utils);
                } catch {
                  return label;
                }
              } else {
                return label;
              }
            }
          }
          link = [route.pathFromRoot.map(v => v.url.map(segment => segment.toString()).join('/')).join('/')];
        }
        const breadcrumb = {
          id: guid(),
          label,
          customTranslate,
          labelFunction,
          link,
          queryParams
        };
        newBreadcrumbs = [...breadcrumbs, breadcrumb];
      }
    }
    if (route.firstChild) {
      return this.buildBreadCrumbs(route.firstChild, availableMenuSections, newBreadcrumbs, lastChild);
    }
    return newBreadcrumbs;
  }

  private menuIdOf(breadcrumbConfig: BreadCrumbConfig<any>): MenuId {
    return breadcrumbConfig.menuId || breadcrumbConfig.menuIdByAuthority?.[getCurrentAuthUser(this.store).authority];
  }

  // Built-in pages can be moved in the custom menu, so the section step shows the page's section in the menu.
  private withMenuSection(breadcrumbs: BreadCrumb[], route: ActivatedRouteSnapshot): BreadCrumb[] {
    const menuSection = this.menuService.pageSection(this.router.url);
    if (menuSection === undefined) {
      return breadcrumbs;
    }
    const breadcrumbConfigs = this.routeChain(route)
      .map(level => level.routeConfig?.data?.breadcrumb as BreadCrumbConfig<any>)
      .filter(breadcrumbConfig => breadcrumbConfig && !breadcrumbConfig.skip);
    const index = breadcrumbConfigs.findIndex(breadcrumbConfig =>
      menuSectionMap.get(this.menuIdOf(breadcrumbConfig))?.type === 'toggle');
    let sectionBreadcrumbs: BreadCrumb[] = [];
    if (menuSection?.isCustom) {
      const {path, queryParams} = this.landingPage(menuSection);
      sectionBreadcrumbs = [{id: guid(), label: menuSection.name, customTranslate: true, link: path, queryParams}];
    } else if (index >= 0 && this.menuIdOf(breadcrumbConfigs[index]) === menuSection?.id) {
      sectionBreadcrumbs = [breadcrumbs[index]];
    }
    return [...breadcrumbs.slice(0, Math.max(index, 0)), ...sectionBreadcrumbs, ...breadcrumbs.slice(index + 1)];
  }

  // A custom section has no page of its own, so its step leads to the section's first page.
  private landingPage(section: MenuSection): MenuSection {
    return section.path ? section : section.pages?.[0] ?? section;
  }

  private routeChain(route: ActivatedRouteSnapshot): ActivatedRouteSnapshot[] {
    return route ? [route, ...this.routeChain(route.firstChild)] : [];
  }

  private lastChild(route: ActivatedRouteSnapshot) {
    let child = route;
    while (child.firstChild !== null) {
      child = child.firstChild;
    }
    return child;
  }

}
