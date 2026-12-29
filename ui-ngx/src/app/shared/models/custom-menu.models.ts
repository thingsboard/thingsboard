// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { defaultUserMenuMap, MenuId, MenuReference, menuSectionMap } from '@core/services/menu.models';
import { deepClone, isNotEmptyStr } from '@core/utils';
import { ValidatorFn } from '@angular/forms';
import { BaseData } from '@shared/models/base-data';
import { CustomMenuId } from '@shared/models/id/custom-menu-id';
import { TenantId } from '@shared/models/id/tenant-id';
import { CustomerId } from '@shared/models/id/customer-id';
import { EntityInfoData, HasTenantId } from '@shared/models/entity.models';
import { Authority } from '@shared/models/authority.enum';

export enum CMScope {
  SYSTEM = 'SYSTEM',
  TENANT = 'TENANT',
  CUSTOMER = 'CUSTOMER'
}

export const cmScopeTranslations = new Map<CMScope, string>(
  [
    [CMScope.SYSTEM, 'custom-menu.scope-system'],
    [CMScope.TENANT, 'custom-menu.scope-tenant'],
    [CMScope.CUSTOMER, 'custom-menu.scope-customer']
  ]
);

export const cmScopeToAuthority = (scope: CMScope): Authority => {
  switch (scope) {
    case CMScope.SYSTEM:
      return Authority.SYS_ADMIN;
    case CMScope.TENANT:
      return Authority.TENANT_ADMIN;
    case CMScope.CUSTOMER:
      return Authority.CUSTOMER_USER;
  }
};

export enum CMAssigneeType {
  NO_ASSIGN = 'NO_ASSIGN',
  ALL = 'ALL',
  CUSTOMERS = 'CUSTOMERS',
  USERS = 'USERS',
  USER_GROUPS = 'USER_GROUPS',
}

const cmAssigneeTypeTranslationsMap = new Map<CMAssigneeType, string>(
  [
    [CMAssigneeType.NO_ASSIGN, 'custom-menu.assignee-no-assign'],
    [CMAssigneeType.CUSTOMERS, 'custom-menu.assignee-customers'],
    [CMAssigneeType.USERS, 'custom-menu.assignee-users'],
    [CMAssigneeType.USER_GROUPS, 'custom-menu.assignee-user-group-names'],
  ]
);

export const cmAssigneeTypeTranslations = (assigneeType: CMAssigneeType, scope: CMScope) => {
  if (assigneeType === CMAssigneeType.ALL) {
    switch (scope) {
      case CMScope.TENANT:
        return 'custom-menu.assignee-tenant-all';
      case CMScope.CUSTOMER:
        return 'custom-menu.assignee-customer-all';
    }
  }
  return cmAssigneeTypeTranslationsMap.has(assigneeType) ? cmAssigneeTypeTranslationsMap.get(assigneeType) : assigneeType;
};

export interface CustomMenuInfo extends BaseData<CustomMenuId>, HasTenantId {
  tenantId?: TenantId;
  customerId?: CustomerId;
  name: string;
  scope: CMScope;
  assigneeType: CMAssigneeType;
  userGroupNames?: string[];
}

export enum MenuItemType {
  DEFAULT = 'DEFAULT',
  HOME = 'HOME',
  CUSTOM = 'CUSTOM'
}

export interface MenuItem {
  type?: MenuItemType;
  name?: string;
  icon?: string;
  visible?: boolean;
  pages?: MenuItem[];
  id?: MenuId;
}

export interface DefaultMenuItem extends MenuItem {
  id: MenuId;
}

export enum HomeMenuItemType {
  DEFAULT = 'DEFAULT',
  DASHBOARD = 'DASHBOARD'
}

export const homeMenuItemTypes = Object.keys(HomeMenuItemType) as HomeMenuItemType[];

export const homeMenuItemTypeTranslations = new Map<HomeMenuItemType, string>(
  [
    [HomeMenuItemType.DEFAULT, 'custom-menu.home-menu-item-type-default'],
    [HomeMenuItemType.DASHBOARD, 'custom-menu.home-menu-item-type-dashboard']
  ]
);

export interface HomeMenuItem extends DefaultMenuItem {
  id: MenuId.home;
  homeType: HomeMenuItemType;
  dashboardId?: string;
  hideDashboardToolbar?: boolean;
}

export enum CMItemType {
  LINK = 'LINK',
  SECTION = 'SECTION'
}

export const cmItemTypes = Object.keys(CMItemType) as CMItemType[];

export const cmItemTypeTranslations = new Map<CMItemType, string>(
  [
    [CMItemType.LINK, 'custom-menu.item-type-link'],
    [CMItemType.SECTION, 'custom-menu.item-type-section']
  ]
);

export enum CMItemLinkType {
  URL = 'URL',
  DASHBOARD = 'DASHBOARD'
}

export const cmLinkTypes = Object.keys(CMItemLinkType) as CMItemLinkType[];

export const cmLinkTypeTranslations = new Map<CMItemLinkType, string>(
  [
    [CMItemLinkType.URL, 'custom-menu.link-type-url'],
    [CMItemLinkType.DASHBOARD, 'custom-menu.link-type-dashboard']
  ]
);

export interface CustomMenuItem extends MenuItem {
  name: string;
  icon: string;
  menuItemType: CMItemType;
  linkType?: CMItemLinkType;
  dashboardId?: string;
  hideDashboardToolbar?: boolean;
  url?: string;
  setAccessToken?: boolean;
}

export interface CustomMenuConfig {
  items: MenuItem[];
}

export interface CustomMenu extends CustomMenuInfo {
  config: CustomMenuConfig;
}

export interface CustomMenuDeleteResult {
  success: boolean;
  assigneeType: CMAssigneeType;
  assigneeList: EntityInfoData[];
  error?: any;
}

export const toCustomMenuDeleteResult = (e?: any): CustomMenuDeleteResult => {
  const result = {success: true} as CustomMenuDeleteResult;
  if (e?.status === 400 && e?.error?.success === false && (e?.error?.assigneeType && e?.error?.assigneeList)) {
    result.success = false;
    result.assigneeType = e?.error?.assigneeType;
    result.assigneeList = e?.error?.assigneeList;
  } else if (e) {
    result.success = false;
    result.error = e;
  }
  return result;
};

export const isDefaultCustomMenuConflict = (e?: any): boolean =>
  e?.status === 400 && typeof e?.error?.message === 'string' && e?.error?.message.startsWith('There is already default menu for scope');

export const isDefaultMenuItem = (item: MenuItem): item is DefaultMenuItem => {
  const id = (item as DefaultMenuItem).id;
  return isNotEmptyStr(id) && !!MenuId[id];
};

export const hiddenMenuItem = (item: MenuItem): MenuItem =>
  ({...item, visible: false, ...(item.pages ? {pages: item.pages.map(hiddenMenuItem)} : {})});

export const isHomeMenuItem = (item: MenuItem): item is HomeMenuItem =>
  (item as DefaultMenuItem).id === MenuId.home;

export const isCustomMenuItem = (item: MenuItem): item is CustomMenuItem => {
  const customItem = item as CustomMenuItem;
  return isNotEmptyStr(customItem.name)
    && isNotEmptyStr(customItem.menuItemType) && !!CMItemType[customItem.menuItemType];
};

export type CMItemKind = 'home' | 'section' | 'tabbed' | 'item';

interface DefaultPages {
  byId: Map<string, Set<string>>;
  tabIds: Set<string>;
}

let defaultPages: DefaultPages;

// Default pages of every built-in item in any scope, and the ids that are tabs of a page.
const collectDefaultPages = (): DefaultPages => {
  const result: DefaultPages = {byId: new Map(), tabIds: new Set()};
  const collect = (references: MenuReference[]) => references.forEach(reference => {
    if (reference.pages?.length) {
      const ids = result.byId.get(reference.id) ?? new Set<string>();
      const isPage = menuSectionMap.get(reference.id as MenuId)?.type === 'link';
      reference.pages.forEach(page => {
        ids.add(page.id);
        if (isPage) {
          result.tabIds.add(page.id);
        }
      });
      result.byId.set(reference.id, ids);
      collect(reference.pages);
    }
  });
  defaultUserMenuMap.forEach(references => collect(references));
  return result;
};

const getDefaultPages = (): DefaultPages => defaultPages ??= collectDefaultPages();

const defaultPagesOf = (id: string): Set<string> | undefined => getDefaultPages().byId.get(id);

const isTabOfPage = (item: MenuItem): boolean => getDefaultPages().tabIds.has(item.id);

export const cmItemKind = (item: MenuItem): CMItemKind => {
  if (isHomeMenuItem(item)) {
    return 'home';
  }
  if (isDefaultMenuItem(item)) {
    const type = menuSectionMap.get(item.id)?.type;
    if (type === 'toggle') {
      return 'section';
    }
    if (type === 'link' && defaultPagesOf(item.id)) {
      return 'tabbed';
    }
    return 'item';
  }
  return (item as CustomMenuItem).menuItemType === CMItemType.SECTION ? 'section' : 'item';
};

// Neither a built-in item nor a named custom item: dropped on load, so it can't be saved and holds nothing.
const isDroppedMenuItem = (item: MenuItem): boolean => !isDefaultMenuItem(item) && !isCustomMenuItem(item);

export const hasInvalidMenuItem = (item: MenuItem): boolean =>
  isDroppedMenuItem(item) || !!item.pages?.some(hasInvalidMenuItem);

// An emptied built-in section keeps its page list, so new default pages can join it on load.
export const keepsEmptyPageList = (item: MenuItem): boolean => isDefaultMenuItem(item) && cmItemKind(item) === 'section';

// Built-in pages can't be deleted, so they take the place of their deleted section, as hidden as it was.
export const pagesKeptOnDelete = (section: MenuItem): MenuItem[] => (section.pages ?? [])
  .filter(page => isDefaultMenuItem(page))
  .map(page => section.visible !== false ? page : {...page, visible: false});

export const cmItemNameValidator: ValidatorFn = control => isNotEmptyStr(control.value) ? null : {required: true};

export const isCustomizedDefaultMenuItem = (item: MenuItem): boolean =>
  !item.visible || !!item.name || !!item.icon ||
  (isHomeMenuItem(item) && item.homeType !== HomeMenuItemType.DEFAULT);

type DashboardTarget = Pick<CustomMenuItem, 'dashboardId' | 'hideDashboardToolbar'>;
type UrlTarget = Pick<CustomMenuItem, 'url' | 'setAccessToken'>;

const setDashboardTarget = (item: DashboardTarget, source: DashboardTarget | null) => {
  if (source) {
    item.dashboardId = source.dashboardId;
    item.hideDashboardToolbar = source.hideDashboardToolbar;
  } else {
    delete item.dashboardId;
    delete item.hideDashboardToolbar;
  }
};

const setUrlTarget = (item: UrlTarget, source: UrlTarget | null) => {
  if (source) {
    item.url = source.url;
    item.setAccessToken = source.setAccessToken;
  } else {
    delete item.url;
    delete item.setAccessToken;
  }
};

// Takes what the item opens from source and drops the fields its type doesn't use.
export const setMenuItemTarget = (item: MenuItem, target: MenuItem | Pick<HomeMenuItem, 'homeType'>): void => {
  const source = target as Partial<HomeMenuItem & CustomMenuItem>;
  if (isHomeMenuItem(item)) {
    item.homeType = source.homeType;
    setDashboardTarget(item, source.homeType !== HomeMenuItemType.DEFAULT ? source : null);
  } else if (!isDefaultMenuItem(item)) {
    const custom = item as CustomMenuItem;
    if (custom.menuItemType === CMItemType.SECTION) {
      delete custom.linkType;
      setUrlTarget(custom, null);
      setDashboardTarget(custom, null);
    } else {
      custom.linkType = source.linkType;
      const isUrl = source.linkType === CMItemLinkType.URL;
      setUrlTarget(custom, isUrl ? source : null);
      setDashboardTarget(custom, isUrl ? null : source);
    }
  }
};

export const resetDefaultMenuItem = (item: MenuItem): void => {
  item.visible = true;
  delete item.icon;
  delete item.name;
  setMenuItemTarget(item, {homeType: HomeMenuItemType.DEFAULT});
};

// A section holds any page or link but no section, Home or tab; a built-in page holds only its own tabs.
const canContain = (parent: MenuItem, child: MenuItem): boolean => {
  if (isDroppedMenuItem(parent)) {
    return false;
  }
  if (cmItemKind(parent) === 'section') {
    const kind = cmItemKind(child);
    return kind !== 'section' && kind !== 'home' && !isTabOfPage(child);
  }
  return !!defaultPagesOf(parent.id)?.has(child.id);
};

export const canPlaceMenuItem = (item: MenuItem, sourceParent: MenuItem | null, targetParent: MenuItem | null,
                                 sameContainer: boolean): boolean => {
  if (sourceParent && cmItemKind(sourceParent) === 'tabbed') {
    return sameContainer;
  }
  if (targetParent === null) {
    return true;
  }
  // Tabs stay with their page, so only sections take dropped items.
  return cmItemKind(targetParent) === 'section' && canContain(targetParent, item);
};

export const referenceToMenuItem = (reference: MenuReference): DefaultMenuItem => {
  const menuItem: DefaultMenuItem = {
    id: MenuId[reference.id],
    visible: true
  };
  if (isHomeMenuItem(menuItem)) {
    menuItem.homeType = HomeMenuItemType.DEFAULT;
  } else if (reference.pages?.length) {
    menuItem.pages = reference.pages.map(page =>
      referenceToMenuItem(page));
  }
  return menuItem;
};

// A section emptied in the editor has no pages, and a page given pages through the API may have no default ones.
const menuItemsIsEqualToReferences = (items: MenuItem[], references: MenuReference[]): boolean =>
  (items?.length ?? 0) === (references?.length ?? 0) && (items ?? []).every((item, i) => menuItemIsEqualToReference(item, references[i]));

const menuItemIsEqualToReference = (item: MenuItem, reference: MenuReference): boolean => {
  if (isDefaultMenuItem(item) && item.visible) {
    if (item.id !== reference.id || !!item.name || !!item.icon) {
      return false;
    } else {
      if (isHomeMenuItem(item) && item.homeType !== HomeMenuItemType.DEFAULT) {
        return false;
      } else {
        return menuItemsIsEqualToReferences(item.pages, reference.pages);
      }
    }
  } else {
    return false;
  }
};

export const isDefaultMenuConfig = (config: CustomMenuConfig, scope: CMScope): boolean => {
  const authority = cmScopeToAuthority(scope);
  const references = defaultUserMenuMap.get(authority);
  return menuItemsIsEqualToReferences(config?.items, references);
};

const afterLoadMenuItems = (items: MenuItem[]): MenuItem[] => {
  for (const item of items) {
    if (item.type) {
      delete item.type;
    }
    if (item.pages) {
      item.pages = afterLoadMenuItems(item.pages);
    }
  }
  return items;
};

const LEGACY_MENU_IDS: Record<string, string> = {
  ai_solution_creator: 'ai_assistant'
};

const withCurrentMenuIds = (menuItems: MenuItem[]): MenuItem[] => {
  const legacy = (items: MenuItem[]): boolean => items.some(item => !!LEGACY_MENU_IDS[item?.id] || (!!item?.pages && legacy(item.pages)));
  if (!legacy(menuItems)) {
    return menuItems;
  }
  const seen = new Set<string>();
  const migrate = (items: MenuItem[]): MenuItem[] => items.filter(item => !!item).flatMap(item => {
    const id = LEGACY_MENU_IDS[item.id] ?? item.id;
    if (id && seen.has(id)) {
      return [];
    }
    if (id) {
      seen.add(id);
    }
    return [{...item, ...(id ? {id: id as MenuId} : {}), ...(item.pages ? {pages: migrate(item.pages)} : {})}];
  });
  return migrate(menuItems);
};

const forEachMenuItem = (items: MenuItem[], fn: (item: MenuItem) => void) => {
  for (const item of items) {
    fn(item);
    if (item.pages?.length) {
      forEachMenuItem(item.pages, fn);
    }
  }
};

// Real menus settle in two or three passes. The cap stops a menu whose winners keep changing, keeping the last pass.
const MAX_DEDUPE_PASSES = 10;

// A copy users see wins over a hidden one or one in a hidden section, then a copy with its tabs over one without.
const dedupeRank = (item: MenuItem, shown: boolean): number => (shown && item.visible ? 2 : 0) + (item.pages?.length ? 1 : 0);

// Copies of a built-in section become the one that wins, holding the pages of all of them, so none is lost.
const mergeSectionCopies = (items: MenuItem[]): MenuItem[] => {
  const copies = new Map<string, MenuItem[]>();
  for (const item of items) {
    if (isDefaultMenuItem(item) && cmItemKind(item) === 'section') {
      copies.set(item.id, [...(copies.get(item.id) ?? []), item]);
    }
  }
  return items.flatMap(item => {
    const sectionCopies = isDefaultMenuItem(item) ? copies.get(item.id) : undefined;
    if (!sectionCopies || sectionCopies.length < 2) {
      return [item];
    }
    const kept = sectionCopies.reduce((winner, copy) => dedupeRank(copy, true) > dedupeRank(winner, true) ? copy : winner);
    return item === kept ? [{...kept, pages: [kept, ...sectionCopies.filter(copy => copy !== kept)].flatMap(copy => copy.pages ?? [])}] : [];
  });
};

export const dedupeMenuItems = (items: MenuItem[]): MenuItem[] => {
  // Only items under kept ancestors compete, so tabs of a dropped duplicate never displace the tabs of the copy
  // that stays. Dropping a copy can change who wins below it, hence the repeat until the winners settle.
  let kept = new Map<string, MenuItem>();
  let previous: Map<string, MenuItem>;
  let passes = 0;
  do {
    previous = kept;
    kept = new Map<string, MenuItem>();
    const ranks = new Map<MenuItem, number>();
    const pick = (list: MenuItem[], shown: boolean) => {
      for (const item of list) {
        if (isDefaultMenuItem(item)) {
          const current = kept.get(item.id);
          ranks.set(item, dedupeRank(item, shown));
          if (!current || ranks.get(item) > ranks.get(current)) {
            kept.set(item.id, item);
          }
        }
      }
      for (const item of list) {
        const dropped = isDefaultMenuItem(item) && previous.size && previous.get(item.id) !== item;
        if (item.pages && !dropped) {
          pick(item.pages, shown && item.visible);
        }
      }
    };
    pick(items, true);
  } while (++passes < MAX_DEDUPE_PASSES && (previous.size !== kept.size || [...kept].some(([id, item]) => previous.get(id) !== item)));
  const filter = (list: MenuItem[]): MenuItem[] => list
    .filter(item => !isDefaultMenuItem(item) || kept.get(item.id) === item)
    .map(item => item.pages ? {...item, pages: filter(item.pages)} : item);
  return filter(items);
};

// Drops empty items and moves every item its parent can't hold to the top level, right after its top-level ancestor,
// hidden if an ancestor was. A tab away from its page is dropped: it comes back to its page on load.
const liftMisplacedItems = (items: MenuItem[]): MenuItem[] => {
  const result: MenuItem[] = [];
  const clean = (parent: MenuItem, lifted: MenuItem[], hidden: boolean) => {
    if (!parent.pages?.length) {
      if (keepsEmptyPageList(parent)) {
        parent.pages = [];
      }
      return;
    }
    hidden ||= parent.visible === false;
    const pages: MenuItem[] = [];
    for (const child of parent.pages.filter(page => !!page)) {
      if (canContain(parent, child)) {
        pages.push(child);
      } else if (!isTabOfPage(child)) {
        if (hidden) {
          child.visible = false;
        }
        lifted.push(child);
      }
      clean(child, lifted, hidden);
    }
    if (pages.length || cmItemKind(parent) === 'section') {
      parent.pages = pages;
    } else {
      delete parent.pages;
    }
  };
  for (const item of items.filter(menuItem => !!menuItem && !isTabOfPage(menuItem))) {
    const lifted: MenuItem[] = [];
    clean(item, lifted, false);
    result.push(item, ...lifted);
  }
  return result;
};

// Brings a stored menu to the shape the editor and the side menu build on, whatever the JSON holds.
export const normalizeCustomMenuConfig = (config: CustomMenuConfig): CustomMenuConfig => {
  if (!config?.items) {
    return config;
  }
  return {...config, items: dedupeMenuItems(mergeSectionCopies(liftMisplacedItems(withCurrentMenuIds(config.items))))};
};

const withoutPresentItems = (item: MenuItem, presentIds: Set<string>): MenuItem => {
  if (item.pages) {
    item.pages = item.pages.filter(page => !presentIds.has(page.id)).map(page => withoutPresentItems(page, presentIds));
  }
  return item;
};

const mergeFromDefaultMenu = (items: MenuItem[], defaultItems: MenuItem[], presentIds: Set<string>,
                              defaultItemsById: Map<string, MenuItem>): MenuItem[] => {
  const menuItems: MenuItem[] = [];
  const defaultItemsMap = new Map<string, MenuItem>((defaultItems || []).map(item => [item.id, item]));
  for (const item of items) {
    if (item.type !== MenuItemType.CUSTOM && isNotEmptyStr(item.id)) {
      if (defaultItemsMap.has(item.id) || menuSectionMap.has(item.id)) {
        if (item.pages) {
          item.pages = mergeFromDefaultMenu(item.pages, defaultItemsById.get(item.id)?.pages, presentIds, defaultItemsById);
        }
        menuItems.push(item);
        defaultItemsMap.delete(item.id);
      }
    } else if (isCustomMenuItem(item)) {
      if (item.pages) {
        // Built-in pages placed in a custom section get the same clean-up and new tabs as anywhere else.
        item.pages = mergeFromDefaultMenu(item.pages, [], presentIds, defaultItemsById);
      }
      menuItems.push(item);
    }
  }
  for (const item of defaultItemsMap.values()) {
    if (!presentIds.has(item.id)) {
      item.visible = false;
      menuItems.push(withoutPresentItems(item, presentIds));
    }
  }
  return menuItems;
};

export const defaultCustomMenuConfig = (scope: CMScope): CustomMenuConfig => {
  const authority = cmScopeToAuthority(scope);
  const references = defaultUserMenuMap.get(authority) || [];
  return {
    items: references.map(r => referenceToMenuItem(r))
  };
};

export const afterLoadCustomMenuConfig = (config: CustomMenuConfig, scope: CMScope): CustomMenuConfig => {
  const defaultMenuConfig = defaultCustomMenuConfig(scope);
  if (!config?.items?.length) {
    return defaultMenuConfig;
  } else {
    config = normalizeCustomMenuConfig(config);
    const items = config.items;
    const presentIds = new Set<string>();
    forEachMenuItem(items, item => isNotEmptyStr(item.id) && presentIds.add(item.id));
    const defaultItemsById = new Map<string, MenuItem>();
    forEachMenuItem(defaultMenuConfig.items, item => defaultItemsById.set(item.id, item));
    config.items = afterLoadMenuItems(mergeFromDefaultMenu(items, defaultMenuConfig.items, presentIds, defaultItemsById));
    return config;
  }
};

const beforeSaveMenuItems = (items: MenuItem[]): MenuItem[] => {
  for (const item of items) {
    let type: MenuItemType;
    if (isDefaultMenuItem(item)) {
      if (isHomeMenuItem(item)) {
        type = MenuItemType.HOME;
      } else {
        type = MenuItemType.DEFAULT;
      }
    } else {
      type = MenuItemType.CUSTOM;
    }
    item.type = type;
    if (item.pages) {
      item.pages = beforeSaveMenuItems(item.pages);
    }
  }
  return items;
};

export const beforeSaveCustomMenuConfig = (config: CustomMenuConfig, scope: CMScope): CustomMenuConfig => {
  if (isDefaultMenuConfig(config, scope)) {
    return {items: []};
  } else {
    config = deepClone(config);
    config.items = beforeSaveMenuItems(config.items);
    return config;
  }
};
