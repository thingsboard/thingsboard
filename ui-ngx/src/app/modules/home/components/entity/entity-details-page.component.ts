// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { AiAssistantPanelService } from '@core/services/ai-assistant-panel.service';
import { EntityId } from '@shared/models/id/entity-id';
import {
  ChangeDetectionStrategy,
  ChangeDetectorRef,
  Component,
  HostBinding,
  Injector,
  OnDestroy,
  OnInit,
  TemplateRef
} from '@angular/core';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { EntityTableConfig } from '@home/models/entity/entities-table-config.models';
import { BaseData, HasId } from '@shared/models/base-data';
import { ActivatedRoute, Router } from '@angular/router';
import { UntypedFormGroup } from '@angular/forms';
import { TranslateService } from '@ngx-translate/core';
import { deepClone, isDefined, isDefinedAndNotNull, isUndefined, isUndefinedOrNull } from '@core/utils';
import { BroadcastService } from '@core/services/broadcast.service';
import { EntityDetailsPanelComponent } from '@home/components/entity/entity-details-panel.component';
import { DialogService } from '@core/services/dialog.service';
import { EntityGroupStateInfo } from '@home/models/group/group-entities-table-config.models';
import { IEntityDetailsPageComponent } from '@home/models/entity/entity-details-page-component.models';

@Component({
    selector: 'tb-entity-details-page',
    templateUrl: './entity-details-page.component.html',
    styleUrls: ['./entity-details-page.component.scss'],
    changeDetection: ChangeDetectionStrategy.OnPush,
    standalone: false
})
export class EntityDetailsPageComponent extends EntityDetailsPanelComponent implements IEntityDetailsPageComponent, OnInit, OnDestroy {

  headerTitle: string;
  headerSubtitle: string;

  isReadOnly = false;

  entityGroup: EntityGroupStateInfo<BaseData<HasId>>;

  backNavigationCommands?: any[];

  set entitiesTableConfig(entitiesTableConfig: EntityTableConfig<BaseData<HasId>>) {
    if (this.entitiesTableConfigValue !== entitiesTableConfig) {
      this.entitiesTableConfigValue = entitiesTableConfig;
      if (this.entitiesTableConfigValue) {
        this.entitiesTableConfigValue.setEntityDetailsPage(this);
        this.isEdit = false;
        this.entity = null;
      }
    }
  }

  get entitiesTableConfig(): EntityTableConfig<BaseData<HasId>> {
    return this.entitiesTableConfigValue;
  }

  get headerExtensionTemplate(): TemplateRef<unknown> | null {
    return this.entityComponent?.headerExtensionTemplate ?? null;
  }

  @HostBinding('class') 'tb-absolute-fill';

  constructor(private route: ActivatedRoute,
              private router: Router,
              protected injector: Injector,
              protected cd: ChangeDetectorRef,
              private broadcast: BroadcastService,
              private translate: TranslateService,
              private dialogService: DialogService,
              private panelService: AiAssistantPanelService,
              protected store: Store<AppState>) {
    super(store, injector, cd);
    if (isDefinedAndNotNull(this.route.snapshot.data.entityGroup) && isUndefinedOrNull(this.route.snapshot.data.entitiesTableConfig)) {
      this.entityGroup = this.route.snapshot.data.entityGroup;
      this.entitiesTableConfig = this.entityGroup.entityGroupConfig;
    } else {
      this.entitiesTableConfig = this.route.snapshot.data.entitiesTableConfig;
    }
    this.backNavigationCommands = this.route.snapshot.data.backNavigationCommands;
  }

  ngOnInit() {
    this.headerSubtitle = '';
    this.headerSubtitle = this.translate.instant(this.entitiesTableConfig.entityTranslations.details);
    super.init();
    this.entityComponent.isDetailsPage = true;
    this.subscriptions.push(this.entityAction.subscribe((action) => {
      if (action.action === 'delete') {
        this.deleteEntity(action.event, action.entity);
      } else if (action.action === 'reload') {
        this.reload();
      }
    }));
    this.subscriptions.push(this.panelService.updatedData$.subscribe(affected => {
      const id = this.currentEntityId?.id;
      if (!id || !affected.some(entityId => entityId.id === id)) {
        return;
      }
      if (this.isEdit) {
        this.panelService.keepEdits('entity', () => {
          this.onToggleDetailsEditMode();
          this.reload();
        });
      } else {
        this.reload();
      }
    }));
    this.subscriptions.push(this.route.paramMap.subscribe( paramMap => {
      if (this.entitiesTableConfig) {
        const entityType = this.entitiesTableConfig.entityType;
        const id = paramMap.get('entityId');
        this.currentEntityId = { id, entityType };
        this.reload();
        const queryParams = this.route.snapshot.queryParams;
        let selectedTabIndex = 0;
        if (queryParams['selectedTab']) {
          this.router.navigate([], {
            queryParams: {
              selectedTab: null
            },
            queryParamsHandling: 'merge',
            replaceUrl: true
          });
          if (this.entityTabsComponent) {
            const selectedTab: string = queryParams['selectedTab'];
            if (selectedTab) {
              selectedTabIndex = this.entityTabsComponent.resolveTabIndex(selectedTab);
            }
          }
        }
        this.selectedTab = selectedTabIndex;
      }
    }));
  }

  ngOnDestroy() {
    if (this.entitiesTableConfig?.aiAssistantConfig?.view?.entityView) {
      this.panelService.teardown();
    }
    super.ngOnDestroy();
  }

  reload(): void {
    this.reloadEntity().subscribe(() => {
      this.onUpdateEntity();
    });
  }

  onToggleDetailsEditMode() {
    if (this.isEdit) {
      this.entityComponent.entity = this.entity;
      if (this.entityTabsComponent) {
        this.entityTabsComponent.entity = this.entity;
      }
      this.isEdit = !this.isEdit;
    } else {
      this.isEdit = !this.isEdit;
      this.editingEntity = deepClone(this.entity);
      this.entityComponent.entity = this.editingEntity;
      if (this.entityTabsComponent) {
        this.entityTabsComponent.entity = this.editingEntity;
      }
      if (this.entitiesTableConfig.hideDetailsTabsOnEdit) {
        this.selectedTab = 0;
      }
    }
  }

  onApplyDetails() {
    this.saveEntity(false).subscribe((entity) => {
      if (entity) {
        this.onUpdateEntity();
      }
    });
  }

  confirmForm(): UntypedFormGroup {
    return this.detailsForm;
  }

  goBack(): void {
    const commands = this.backNavigationCommands || ['../'];
    this.router.navigate(commands, { relativeTo: this.route });
  }

  private onUpdateEntity() {
    this.broadcast.broadcast('updateBreadcrumb');
    this.isReadOnly = this.entitiesTableConfig.detailsReadonly(this.entity);
    this.headerTitle = this.entitiesTableConfig.entityTitle(this.entity);
    this.updateAiAssistant();
  }

  private updateAiAssistant(): void {
    const config = this.entitiesTableConfig?.aiAssistantConfig;
    if (!config?.view?.entityView || !this.entity?.id) {
      return;
    }
    this.panelService.setEnabled(true);
    this.panelService.setConfig(config);
    this.panelService.setClientContextForView({type: config.view.entityView, entityId: this.entity.id as EntityId});
    this.panelService.setViewName(this.headerTitle);
  }

  private deleteEntity($event: Event, entity: BaseData<HasId>) {
    if ($event) {
      $event.stopPropagation();
    }
    this.dialogService.confirm(
      this.entitiesTableConfig.deleteEntityTitle(entity),
      this.entitiesTableConfig.deleteEntityContent(entity),
      this.translate.instant('action.no'),
      this.translate.instant('action.yes'),
      true
    ).subscribe((result) => {
      if (result) {
        this.entitiesTableConfig.deleteEntity(entity.id).subscribe(
          () => {
            this.goBack();
          }
        );
      }
    });
  }
}
