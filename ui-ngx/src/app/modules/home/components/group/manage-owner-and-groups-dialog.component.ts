// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, Inject, OnInit, SkipSelf } from '@angular/core';
import { ErrorStateMatcher } from '@angular/material/core';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import {
  FormGroupDirective,
  NgForm,
  UntypedFormBuilder,
  UntypedFormControl,
  UntypedFormGroup,
  Validators
} from '@angular/forms';
import { EntityId, entityIdEquals, entityIdsContains, entityIdsEquals } from '@shared/models/id/entity-id';
import { DialogComponent } from '@shared/components/dialog.component';
import { Router } from '@angular/router';
import { GroupEntityInfo } from '@shared/models/base-data';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { Operation } from '@shared/models/security.models';
import { EntityType } from '@shared/models/entity-type.models';
import { OwnerAndGroupsData } from '@home/components/group/owner-and-groups.component';
import { EntityInfoData } from '@shared/models/entity.models';
import { EntityGroupService } from '@core/http/entity-group.service';
import { from, Observable, of } from 'rxjs';
import { catchError, map, mergeMap, toArray } from 'rxjs/operators';
import { TranslateService } from '@ngx-translate/core';
import { DialogService } from '@core/services/dialog.service';
import { ActionNotificationShow } from '@core/notification/notification.actions';

const REQUEST_CONCURRENCY = 5;

export const MANAGE_OWNER_AND_GROUPS_HINT_ID = 'tb-manage-owner-and-groups-hint';

export interface ManageOwnerAndGroupsDialogData {
  groupEntities: GroupEntityInfo<EntityId> | GroupEntityInfo<EntityId>[];
}

interface UpdateTask {
  entityIds: string[];
  request: Observable<unknown>;
}

@Component({
    selector: 'tb-manage-owner-and-groups-dialog',
    templateUrl: './manage-owner-and-groups-dialog.component.html',
    providers: [{ provide: ErrorStateMatcher, useExisting: ManageOwnerAndGroupsDialogComponent }],
    styleUrls: [],
    standalone: false
})
export class ManageOwnerAndGroupsDialogComponent extends
  DialogComponent<ManageOwnerAndGroupsDialogComponent, boolean> implements OnInit, ErrorStateMatcher {

  readonly hintId = MANAGE_OWNER_AND_GROUPS_HINT_ID;

  ownerAndGroupsFormGroup: UntypedFormGroup;

  entities: GroupEntityInfo<EntityId>[];
  entityType: EntityType;
  readonly = false;
  multiSelection = false;
  mixedGroups = false;

  submitted = false;

  private canManageGroups = false;
  private updateAttempted = false;

  constructor(protected store: Store<AppState>,
              protected router: Router,
              @Inject(MAT_DIALOG_DATA) public data: ManageOwnerAndGroupsDialogData,
              @SkipSelf() private errorStateMatcher: ErrorStateMatcher,
              public dialogRef: MatDialogRef<ManageOwnerAndGroupsDialogComponent, boolean>,
              public fb: UntypedFormBuilder,
              private userPermissionsService: UserPermissionsService,
              private entityGroupService: EntityGroupService,
              private dialogService: DialogService,
              private translate: TranslateService) {
    super(store, router, dialogRef);
    this.entities = Array.isArray(data.groupEntities) ? data.groupEntities : [data.groupEntities];
    this.entityType = this.entities[0].id.entityType as EntityType;
    this.readonly = !this.userPermissionsService.hasManageOwnerAndGroupsPermission(this.entityType);
    this.canManageGroups = this.userPermissionsService.hasGenericEntityGroupTypePermission(Operation.ADD_TO_GROUP, this.entityType) &&
      this.userPermissionsService.hasGenericEntityGroupTypePermission(Operation.REMOVE_FROM_GROUP, this.entityType);
  }

  ngOnInit(): void {
    const { ownerId, ownerName, groups } = this.entities[0];
    const sameGroups = this.allSameGroups();
    this.multiSelection = this.entities.length > 1;
    this.mixedGroups = !sameGroups;

    const ownerAndGroups: OwnerAndGroupsData = {
      owner: this.allSameOwner() ? (ownerName ? { id: ownerId, name: ownerName } : ownerId) : null,
      groups: sameGroups ? groups : null
    };

    this.ownerAndGroupsFormGroup = this.fb.group({
      ownerAndGroups: [ownerAndGroups, [Validators.required]]
    });
  }

  isErrorState(control: UntypedFormControl | null, form: FormGroupDirective | NgForm | null): boolean {
    const originalErrorState = this.errorStateMatcher.isErrorState(control, form);
    const customErrorState = !!(control && control.invalid && this.submitted);
    return originalErrorState || customErrorState;
  }

  cancel(): void {
    this.dialogRef.close(this.updateAttempted);
  }

  update(): void {
    this.submitted = true;
    const { owner, groups }: OwnerAndGroupsData = this.ownerAndGroupsFormGroup.get('ownerAndGroups').value;
    const targetOwnerId = this.resolveOwnerId(owner);
    const tasks = this.buildTasks(targetOwnerId, this.toGroupIds(groups));
    if (!tasks.length) {
      this.dialogRef.close(this.updateAttempted);
      return;
    }
    const changeOwnerCount = this.entities.filter(entity => !entityIdEquals(targetOwnerId, entity.ownerId)).length;
    if (this.multiSelection && changeOwnerCount) {
      this.dialogService.confirm(
        this.translate.instant('entity-group.confirm-change-owner-title', {count: changeOwnerCount}),
        this.translate.instant('entity-group.confirm-change-owner-and-groups-text')
      ).subscribe(confirmed => {
        if (confirmed) {
          this.runTasks(tasks);
        }
      });
    } else {
      this.runTasks(tasks);
    }
  }

  private runTasks(tasks: UpdateTask[]): void {
    this.updateAttempted = true;
    from(tasks).pipe(
      mergeMap(({entityIds, request}) => request.pipe(
        map((): string[] => []),
        catchError(() => of(entityIds))
      ), REQUEST_CONCURRENCY),
      toArray()
    ).subscribe(results => {
      const failedCount = new Set(results.flat()).size;
      if (failedCount && !this.multiSelection) {
        return;
      }
      if (failedCount) {
        this.store.dispatch(new ActionNotificationShow({
          message: this.translate.instant('entity-group.manage-owner-and-groups-failed',
            {failed: failedCount, total: this.entities.length}),
          type: 'error'
        }));
      }
      this.dialogRef.close(true);
    });
  }

  private buildTasks(targetOwnerId: EntityId, targetGroupIds: EntityId[]): UpdateTask[] {
    const config = {ignoreErrors: this.multiSelection};
    const tasks: UpdateTask[] = [];
    const addEntityIdsByGroup = new Map<string, string[]>();
    const removeEntityIdsByGroup = new Map<string, string[]>();
    const keepGroups = !this.canManageGroups || (this.mixedGroups && !targetGroupIds.length);

    for (const entity of this.entities) {
      if (!entityIdEquals(targetOwnerId, entity.ownerId)) {
        const entityGroupIds = targetGroupIds.length ? targetGroupIds.map(groupId => groupId.id) : null;
        tasks.push({
          entityIds: [entity.id.id],
          request: this.entityGroupService.changeEntityOwner(targetOwnerId, entity.id, entityGroupIds, config)
        });
      } else if (!keepGroups) {
        const existingGroupIds = this.toGroupIds(entity.groups);
        targetGroupIds.filter(groupId => !entityIdsContains(existingGroupIds, groupId))
          .forEach(groupId => this.addToBucket(addEntityIdsByGroup, groupId.id, entity.id.id));
        existingGroupIds.filter(groupId => !entityIdsContains(targetGroupIds, groupId))
          .forEach(groupId => this.addToBucket(removeEntityIdsByGroup, groupId.id, entity.id.id));
      }
    }
    addEntityIdsByGroup.forEach((entityIds, groupId) =>
      tasks.push({entityIds, request: this.entityGroupService.addEntitiesToEntityGroup(groupId, entityIds, config)}));
    removeEntityIdsByGroup.forEach((entityIds, groupId) =>
      tasks.push({entityIds, request: this.entityGroupService.removeEntitiesFromEntityGroup(groupId, entityIds, config)}));
    return tasks;
  }

  private addToBucket(bucket: Map<string, string[]>, groupId: string, entityId: string): void {
    const entityIds = bucket.get(groupId);
    if (entityIds) {
      entityIds.push(entityId);
    } else {
      bucket.set(groupId, [entityId]);
    }
  }

  private toGroupIds(groups: EntityInfoData[] | null | undefined): EntityId[] {
    return (groups ?? []).map(group => group.id);
  }

  private resolveOwnerId(owner: EntityInfoData | EntityId): EntityId {
    return (owner as EntityInfoData).name ? (owner as EntityInfoData).id : owner as EntityId;
  }

  private allSameOwner(): boolean {
    return this.entities.every(entity => entityIdEquals(entity.ownerId, this.entities[0].ownerId));
  }

  private allSameGroups(): boolean {
    const firstGroupIds = this.toGroupIds(this.entities[0].groups);
    return this.entities.every(entity => entityIdsEquals(this.toGroupIds(entity.groups), firstGroupIds));
  }
}
