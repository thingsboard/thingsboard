// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  input,
  output,
  signal,
  viewChild
} from '@angular/core';
import { takeUntilDestroyed, toObservable, toSignal } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { ComponentType } from '@angular/cdk/portal';
import { MatDialog } from '@angular/material/dialog';
import { TranslateService } from '@ngx-translate/core';
import { Store } from '@ngrx/store';
import { catchError, combineLatest, defer, EMPTY, filter, finalize, map, merge, Observable, Subject, switchMap, tap } from 'rxjs';
import { EntityId } from '@shared/models/id/entity-id';
import { EntityType } from '@shared/models/entity-type.models';
import {
  EDGE_ASSIGNMENT_SECTIONS,
  EdgeAssignmentRow,
  EdgeAssignments,
  EdgeAssignmentSection,
  EdgeAssignmentSource,
  sectionRows
} from '@shared/models/edge-profile.models';
import { EdgeProfileService } from '@core/http/edge-profile.service';
import { EdgeProfileJobStatusComponent } from '@home/components/edge/edge-profile-job-status.component';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { groupResourceByGroupType, Operation, Resource } from '@shared/models/security.models';
import { Authority } from '@shared/models/authority.enum';
import { EdgeService } from '@core/http/edge.service';
import { EntityGroupService } from '@core/http/entity-group.service';
import { RuleChainService } from '@core/http/rule-chain.service';
import { IntegrationService } from '@core/http/integration.service';
import { SchedulerEventService } from '@core/http/scheduler-event.service';
import { DialogService } from '@core/services/dialog.service';
import { AddEntityGroupsToEdgeDialogComponent } from '@home/dialogs/add-entity-groups-to-edge-dialog.component';
import { AddEntityGroupsToEdgeDialogData } from '@home/dialogs/add-entity-groups-to-edge-dialog.models';
import {
  AddEntitiesToEdgeDialogComponent,
  AddEntitiesToEdgeDialogData
} from '@home/dialogs/add-entities-to-edge-dialog.component';
import {
  AddEdgeProfileAssignmentDialogComponent,
  AddEdgeProfileAssignmentDialogData
} from '@home/components/edge/add-edge-profile-assignment-dialog.component';
import { getEntityDetailsPageURL } from '@core/utils';
import { AppState } from '@core/core.state';
import { getCurrentAuthUser } from '@core/auth/auth.selectors';
import { TenantId } from '@shared/models/id/tenant-id';
import { CustomerId } from '@shared/models/id/customer-id';
import { NULL_UUID } from '@shared/models/id/has-uuid';

export const EDGE_ASSIGNMENTS_PAGE_SIZE = 5;

const DEFAULT_OPEN_SECTIONS = ['deviceGroups', 'ruleChains'];

type SourceFilter = 'all' | EdgeAssignmentSource;

interface RowView {
  row: EdgeAssignmentRow;
  ownerLabel: string;
  canSetRoot: boolean;
  setRootLabel: string;
  canRemove: boolean;
  removeLabel: string;
  removeIcon: string;
}

interface SectionView {
  section: EdgeAssignmentSection;
  isRuleChains: boolean;
  open: boolean;
  canEdit: boolean;
  total: number;
  matched: number;
  profileCount: number;
  edgeCount: number;
  rows: RowView[];
  range: string;
  hasPrev: boolean;
  hasNext: boolean;
}

@Component({
  selector: 'tb-edge-assignments',
  templateUrl: './edge-assignments.component.html',
  styleUrls: ['./edge-assignments.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: false
})
export class EdgeAssignmentsComponent {

  private readonly edgeProfileService = inject(EdgeProfileService);
  private readonly userPermissionsService = inject(UserPermissionsService);
  private readonly edgeService = inject(EdgeService);
  private readonly entityGroupService = inject(EntityGroupService);
  private readonly ruleChainService = inject(RuleChainService);
  private readonly integrationService = inject(IntegrationService);
  private readonly schedulerEventService = inject(SchedulerEventService);
  private readonly dialog = inject(MatDialog);
  private readonly dialogService = inject(DialogService);
  private readonly translate = inject(TranslateService);
  private readonly store: Store<AppState> = inject(Store);

  readonly mode = input<'profile' | 'edge'>('profile');
  readonly entityId = input<EntityId>();
  readonly active = input(true);
  readonly readonly = input(false);

  // assign, unassign and set-root bump the entity's version server side, so the details form must reload its copy
  readonly assignmentsChanged = output<void>();

  readonly sourceValues = EdgeAssignmentSource;
  readonly isTenantAdmin = getCurrentAuthUser(this.store).authority === Authority.TENANT_ADMIN;
  readonly searchControl = new FormControl('', {nonNullable: true});
  readonly textSearchMode = signal(false);
  readonly sourceFilter = signal<SourceFilter>('all');
  readonly assignments = signal<EdgeAssignments | null>(null);
  readonly loading = signal(false);

  private readonly searchInput = viewChild<ElementRef<HTMLInputElement>>('searchInput');
  private readonly jobStatus = viewChild<EdgeProfileJobStatusComponent>('jobStatus');
  private readonly searchText = toSignal(this.searchControl.valueChanges, {initialValue: ''});
  private readonly openSections = signal(new Set<string>(DEFAULT_OPEN_SECTIONS));
  private readonly pages = signal<Record<string, number>>({});
  private readonly reload$ = new Subject<void>();

  readonly isProfile = computed(() => this.mode() === 'profile');

  readonly profileUrl = computed(() => {
    const edgeProfileId = this.assignments()?.edgeProfileId;
    return edgeProfileId ? getEntityDetailsPageURL(edgeProfileId.id, EntityType.EDGE_PROFILE) : null;
  });

  // the profile pages are tenant-admin only and guard on EDGE_PROFILE read, so anyone else would land on a denied page
  readonly canOpenProfile = computed(() => !!this.profileUrl() && this.isTenantAdmin &&
    this.userPermissionsService.hasGenericPermission(Resource.EDGE_PROFILE, Operation.READ));

  readonly rootRuleChainName = computed(() => this.assignments()?.ruleChains.find(r => r.root)?.name || '');

  // a profile with no root of its own cannot be the source of this edge's root either, so that case is an override too
  readonly rootOverridden = computed(() => {
    const a = this.assignments();
    return !this.isProfile() && !!a?.rootRuleChainId && a.rootRuleChainId.id !== a.profileRootRuleChainId?.id;
  });

  readonly profileRootRuleChainName = computed(() => {
    const a = this.assignments();
    return a?.ruleChains.find(r => r.id.id === a.profileRootRuleChainId?.id)?.name || '';
  });

  readonly allOpen = computed(() => EDGE_ASSIGNMENT_SECTIONS.every(s => this.openSections().has(s.key)));

  readonly sectionGroups = computed(() => {
    const views = this.visibleSections().map(section => this.sectionView(section));
    return [
      {label: 'edge-profile.entity-groups', sections: views.filter(v => v.section.group === 'entity')},
      {label: 'edge-profile.logic-and-processing', sections: views.filter(v => v.section.group === 'logic')}
    ];
  });

  constructor() {
    let shownEntityId: string;
    const entityChange$ = toObservable(this.entityId).pipe(
      tap(entityId => {
        if (entityId?.id !== shownEntityId) {
          shownEntityId = entityId?.id;
          this.assignments.set(null);
        }
      })
    );
    merge(
      combineLatest([entityChange$, toObservable(this.active)]).pipe(
        filter(([entityId, active]) => !!entityId && active),
        map(([entityId]) => entityId.id)
      ),
      this.reload$.pipe(map(() => this.entityId()?.id), filter(id => !!id))
    ).pipe(
      switchMap(id => this.loadAssignments(id)),
      takeUntilDestroyed()
    ).subscribe(assignments => {
      this.assignments.set(assignments);
      this.pages.set({});
    });
    this.searchControl.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => this.pages.set({}));
  }

  setSourceFilter(value: SourceFilter) {
    this.sourceFilter.set(value);
    this.pages.set({});
  }

  enterFilterMode() {
    this.textSearchMode.set(true);
    setTimeout(() => this.searchInput()?.nativeElement.focus(), 10);
  }

  exitFilterMode() {
    this.textSearchMode.set(false);
    this.searchControl.setValue('');
  }

  setOpen(section: EdgeAssignmentSection, open: boolean) {
    if (this.openSections().has(section.key) === open) {
      return;
    }
    const next = new Set(this.openSections());
    if (open) {
      next.add(section.key);
    } else {
      next.delete(section.key);
    }
    this.openSections.set(next);
  }

  toggleAll() {
    this.openSections.set(this.allOpen() ? new Set() : new Set(EDGE_ASSIGNMENT_SECTIONS.map(s => s.key)));
  }

  changePage(section: EdgeAssignmentSection, delta: number, $event: Event) {
    $event.stopPropagation();
    this.pages.update(pages => ({...pages, [section.key]: (pages[section.key] ?? 0) + delta}));
  }

  setRoot(row: EdgeAssignmentRow, $event: Event) {
    $event.stopPropagation();
    const entityId = this.entityId().id;
    const assignments = this.assignments();
    const title = this.translate.instant(this.isProfile() ? 'edge-profile.set-root-title' : 'edge.set-root-title', {ruleChainName: row.name});
    const text = this.isProfile()
      ? this.translate.instant('edge-profile.set-root-text', {count: assignments.edgesCount})
      : this.translate.instant('edge.set-root-text', {profileName: assignments.edgeProfileName});
    this.dialogService.confirm(title, text, this.translate.instant('action.no'), this.translate.instant('action.yes'), true)
      .subscribe(res => {
        if (res) {
          const request$: Observable<unknown> = this.isProfile()
            ? this.edgeProfileService.setRootRuleChain(entityId, row.id.id)
            : this.edgeService.setEdgeRootRuleChain(entityId, row.id.id);
          request$.subscribe(() => this.reloadAfterChange());
        }
      });
  }

  remove(section: EdgeAssignmentSection, row: EdgeAssignmentRow, $event: Event) {
    $event.stopPropagation();
    const entityId = this.entityId().id;
    const assignments = this.assignments();
    const title = this.isProfile()
      ? this.translate.instant('edge-profile.remove-row-title', {name: row.name, profileName: assignments.edgeProfileName})
      : this.translate.instant('edge.unassign-row-title', {name: row.name});
    const isGroup = section.entityType === EntityType.ENTITY_GROUP;
    const text = this.isProfile()
      ? this.translate.instant(isGroup ? 'edge-profile.remove-group-row-text' : 'edge-profile.remove-row-text', {count: assignments.edgesCount})
      : this.translate.instant(isGroup ? 'edge.unassign-group-row-text' : 'edge.unassign-row-text');
    this.dialogService.confirm(title, text, this.translate.instant('action.no'), this.translate.instant('action.yes'), true)
      .subscribe(res => {
        if (res) {
          this.removeRequest(entityId, section, row).subscribe(() => this.reloadAfterChange());
        }
      });
  }

  add(section: EdgeAssignmentSection, $event: Event) {
    $event.stopPropagation();
    const entityId = this.entityId().id;
    if (this.isProfile()) {
      // the tenant is only the starting owner: the dialog lets the user pick a customer below it
      this.openAddDialog<AddEdgeProfileAssignmentDialogData>(AddEdgeProfileAssignmentDialogComponent, {
        edgeProfileId: entityId,
        section,
        ownerId: new TenantId(getCurrentAuthUser(this.store).tenantId),
        edgeId: null,
        groupType: section.groupType,
        existingIds: sectionRows(this.assignments(), section).map(row => row.id.id)
      });
    } else if (section.entityType === EntityType.ENTITY_GROUP) {
      this.edgeService.getEdge(entityId).subscribe(edge => {
        const ownerId = edge.customerId && edge.customerId.id !== NULL_UUID ? new CustomerId(edge.customerId.id) : new TenantId(edge.tenantId.id);
        this.openAddDialog<AddEntityGroupsToEdgeDialogData>(AddEntityGroupsToEdgeDialogComponent, {
          ownerId,
          groupType: section.groupType,
          edgeId: entityId,
          addEntityGroupsToEdgeTitle: section.assignLabel,
          confirmSelectTitle: 'action.assign',
          notFoundText: 'entity-group.no-entity-groups-matching',
          requiredText: 'entity-group.target-entity-group-required'
        });
      });
    } else {
      const onAdded = section.entityType === EntityType.RULE_CHAIN ? () => this.warnAboutMissingRelatedRuleChains(entityId) : undefined;
      this.openAddDialog<AddEntitiesToEdgeDialogData>(AddEntitiesToEdgeDialogComponent,
        {edgeId: entityId, entityType: section.entityType}, onAdded);
    }
  }

  private loadAssignments(id: string): Observable<EdgeAssignments> {
    return defer(() => {
      this.loading.set(true);
      const request$ = this.isProfile()
        ? this.edgeProfileService.getEdgeProfileAssignments(id)
        : this.edgeService.getEdgeAssignments(id);
      return request$.pipe(
        catchError(() => EMPTY),
        finalize(() => this.loading.set(false))
      );
    });
  }

  private reloadAfterChange() {
    this.reload$.next();
    this.jobStatus()?.refresh();
    this.assignmentsChanged.emit();
  }

  private openAddDialog<D>(component: ComponentType<unknown>, data: D, onAdded = () => this.reloadAfterChange()) {
    this.dialog.open<unknown, D, unknown>(component, {
      disableClose: true,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data
    }).afterClosed().subscribe(result => {
      if (result) {
        onAdded();
      }
    });
  }

  // on the edge side rule chains and integrations are tenant-level and the server returns them to tenant admins only
  private visibleSections(): EdgeAssignmentSection[] {
    if (this.isProfile() || this.isTenantAdmin) {
      return EDGE_ASSIGNMENT_SECTIONS;
    }
    return EDGE_ASSIGNMENT_SECTIONS.filter(s => s.entityType !== EntityType.RULE_CHAIN && s.entityType !== EntityType.INTEGRATION);
  }

  private sectionView(section: EdgeAssignmentSection): SectionView {
    const text = this.searchText().toLowerCase();
    const source = this.sourceFilter();
    const all = sectionRows(this.assignments(), section);
    const matched = all
      .filter(row => !text || this.matchesSearch(section, row, text))
      .filter(row => source === 'all' || row.source === source)
      .sort((a, b) => a.name.localeCompare(b.name));
    const page = this.pages()[section.key] ?? 0;
    const start = page * EDGE_ASSIGNMENTS_PAGE_SIZE;
    const end = Math.min(start + EDGE_ASSIGNMENTS_PAGE_SIZE, matched.length);
    const isRuleChains = section.key === 'ruleChains';
    const canEdit = this.canEdit(section);
    return {
      section,
      isRuleChains,
      open: this.openSections().has(section.key),
      canEdit,
      total: all.length,
      matched: matched.length,
      profileCount: this.countBySource(matched, EdgeAssignmentSource.PROFILE),
      edgeCount: this.countBySource(matched, EdgeAssignmentSource.EDGE),
      rows: matched.slice(start, end).map(row => this.rowView(row, isRuleChains, canEdit)),
      range: matched.length
        ? this.translate.instant('edge-profile.range', {start: start + 1, end, total: matched.length})
        : this.translate.instant('edge-profile.range-empty'),
      hasPrev: page > 0,
      hasNext: end < matched.length
    };
  }

  private rowView(row: EdgeAssignmentRow, isRuleChains: boolean, canEdit: boolean): RowView {
    const locked = !this.isProfile() && row.source === EdgeAssignmentSource.PROFILE;
    return {
      row,
      ownerLabel: this.ownerLabel(row),
      canSetRoot: canEdit && isRuleChains && !row.root,
      setRootLabel: this.isProfile()
        ? this.translate.instant(row.root ? 'edge-profile.already-root' : 'edge-profile.set-root')
        : this.translate.instant(row.root ? 'edge.already-root' : 'edge.set-root'),
      canRemove: canEdit && !row.root && !locked,
      removeLabel: this.removeLabel(row, locked),
      removeIcon: locked ? 'lock_outline' : (this.isProfile() ? 'close' : 'assignment_return')
    };
  }

  // a profile-sourced row (root included) can only be changed on the profile, so that message wins over the root one
  private removeLabel(row: EdgeAssignmentRow, locked: boolean): string {
    if (locked) {
      return this.translate.instant('edge.comes-from-profile', {profileName: this.assignments()?.edgeProfileName});
    }
    if (row.root) {
      return this.translate.instant(this.isProfile() ? 'edge-profile.root-cannot-be-removed' : 'edge.root-cannot-be-unassigned');
    }
    return this.translate.instant(this.isProfile() ? 'edge-profile.remove-from-profile' : 'edge.unassign-from-this-edge');
  }

  // mirrors the RBAC checks of the assign/unassign endpoints, so a customer user may manage groups on their own edge
  private canEdit(section: EdgeAssignmentSection): boolean {
    if (this.readonly()) {
      return false;
    }
    if (this.isProfile()) {
      return true;
    }
    switch (section.entityType) {
      case EntityType.RULE_CHAIN:
        return this.isTenantAdmin && this.userPermissionsService.hasGenericPermission(Resource.RULE_CHAIN, Operation.WRITE);
      case EntityType.INTEGRATION:
        return this.isTenantAdmin && this.userPermissionsService.hasGenericPermission(Resource.INTEGRATION, Operation.WRITE);
      case EntityType.SCHEDULER_EVENT:
        return this.userPermissionsService.hasGenericPermission(Resource.SCHEDULER_EVENT, Operation.WRITE);
      case EntityType.ENTITY_GROUP:
        return this.userPermissionsService.hasGenericPermission(groupResourceByGroupType.get(section.groupType), Operation.WRITE);
      default:
        return false;
    }
  }

  private countBySource(rows: EdgeAssignmentRow[], source: EdgeAssignmentSource): number {
    return rows.filter(row => row.source === source).length;
  }

  // matches every column the section renders, so a search for an owner or a profile name finds the row the user sees
  private matchesSearch(section: EdgeAssignmentSection, row: EdgeAssignmentRow, text: string): boolean {
    if (row.name.toLowerCase().includes(text)) {
      return true;
    }
    if (section.key !== 'ruleChains' && this.ownerLabel(row).toLowerCase().includes(text)) {
      return true;
    }
    return !this.isProfile() && this.sourceLabel(row).toLowerCase().includes(text);
  }

  private ownerLabel(row: EdgeAssignmentRow): string {
    return row.ownerId?.entityType === EntityType.TENANT
      ? this.translate.instant('tenant.tenant')
      : (row.ownerName ?? '');
  }

  private sourceLabel(row: EdgeAssignmentRow): string {
    return row.source === EdgeAssignmentSource.PROFILE
      ? (this.assignments()?.edgeProfileName ?? '')
      : this.translate.instant('edge.this-edge');
  }

  // an edge rule chain whose input node forwards to a chain the edge lacks dead-ends messages, and assign doesn't check
  private warnAboutMissingRelatedRuleChains(edgeId: string) {
    this.edgeService.findMissingToRelatedRuleChains(edgeId).subscribe(missingRuleChains => {
      if (!missingRuleChains || !Object.keys(missingRuleChains).length) {
        this.reloadAfterChange();
        return;
      }
      const formatted = Object.keys(missingRuleChains)
        .map(name => `- '${name}': '${missingRuleChains[name].join('\', \'')}'`)
        .join('<br>');
      this.dialogService.alert(
        this.translate.instant('edge.missing-related-rule-chains-title'),
        this.translate.instant('edge.missing-related-rule-chains-text', {missingRuleChains: formatted}),
        this.translate.instant('action.close'), true
      ).subscribe(() => this.reloadAfterChange());
    });
  }

  private removeRequest(id: string, section: EdgeAssignmentSection, row: EdgeAssignmentRow): Observable<unknown> {
    if (this.isProfile()) {
      switch (section.entityType) {
        case EntityType.RULE_CHAIN: return this.edgeProfileService.removeRuleChain(id, row.id.id);
        case EntityType.INTEGRATION: return this.edgeProfileService.removeIntegration(id, row.id.id);
        case EntityType.SCHEDULER_EVENT: return this.edgeProfileService.removeSchedulerEvent(id, row.id.id);
        case EntityType.ENTITY_GROUP: return this.edgeProfileService.removeEntityGroup(id, row.id.id, section.groupType);
        default: throw new Error(`Unsupported edge assignment section ${section.key}`);
      }
    }
    switch (section.entityType) {
      case EntityType.RULE_CHAIN: return this.ruleChainService.unassignRuleChainFromEdge(id, row.id.id);
      case EntityType.INTEGRATION: return this.integrationService.unassignIntegrationFromEdge(id, row.id.id);
      case EntityType.SCHEDULER_EVENT: return this.schedulerEventService.unassignSchedulerEventFromEdge(id, row.id.id);
      case EntityType.ENTITY_GROUP: return this.entityGroupService.unassignEntityGroupFromEdge(id, row.id.id, section.groupType);
      default: throw new Error(`Unsupported edge assignment section ${section.key}`);
    }
  }
}
