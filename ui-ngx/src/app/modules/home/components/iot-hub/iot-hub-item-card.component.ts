// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { Component, EventEmitter, Input, Output } from '@angular/core';
import { MpItemVersionView, cfTypeTranslations, cfTypeIcons, ruleChainTypeTranslations, widgetTypeTranslations } from '@shared/models/iot-hub/iot-hub-version.models';
import { getItemTypeIcon, isCompactItemType, ItemType } from '@shared/models/iot-hub/iot-hub-item.models';
import { IotHubInstalledItem } from '@shared/models/iot-hub/iot-hub-installed-item.models';
import { TranslateService } from '@ngx-translate/core';
import { IotHubApiService } from '@core/http/iot-hub-api.service';
import {
  iotHubItemActionLabel,
  isBuiltInItem,
  requiredTrendzVersion,
  requiresTrendz
} from '@home/components/iot-hub/iot-hub-utils';
import { WhiteLabelingService } from '@core/http/white-labeling.service';

@Component({
  selector: 'tb-iot-hub-item-card',
  standalone: false,
  templateUrl: './iot-hub-item-card.component.html',
  styleUrls: ['./iot-hub-item-card.component.scss']
})
export class TbIotHubItemCardComponent {

  @Input() item: MpItemVersionView;
  @Input() installedItem: IotHubInstalledItem;
  @Input() installedItemsCount = 0;
  @Input() showCreator = true;
  @Input() showTypeChip = true;
  @Input() showSubtype = false;
  @Input() mode: 'default' | 'add' = 'default';
  /**
   * `auto`: compact row for the types with nothing to preview (single-type grids widen their
   * cells for it). `preview`: the tall card for every type, for grids that mix types.
   */
  @Input() layout: 'auto' | 'preview' = 'auto';
  @Output() cardClick = new EventEmitter<MpItemVersionView>();
  @Output() creatorClick = new EventEmitter<string>();
  @Output() installClick = new EventEmitter<MpItemVersionView>();
  @Output() updateClick = new EventEmitter<MpItemVersionView>();
  @Output() deleteClick = new EventEmitter<MpItemVersionView>();
  @Output() addClick = new EventEmitter<MpItemVersionView>();
  @Output() guideClick = new EventEmitter<MpItemVersionView>();

  constructor(
    private translate: TranslateService,
    private iotHubApiService: IotHubApiService,
    private wl: WhiteLabelingService
  ) {}

  get requiresTrendz(): boolean {
    return requiresTrendz(this.item);
  }

  get trendzName(): string {
    return this.translate.instant(this.wl.getTrendzName());
  }

  get trendzTooltip(): string {
    return this.translate.instant('iot-hub.requires-trendz-tooltip', {
      name: this.trendzName,
      version: requiredTrendzVersion(this.item)
    });
  }

  // Install counters mean nothing for content the tenant already has, so the counter and the
  // separator that would dangle next to it are both derived from this one boolean.
  get showInstallCount(): boolean {
    return !isBuiltInItem(this.item);
  }

  get actionLabel(): string {
    return iotHubItemActionLabel(this.item, this.mode === 'add' ? 'add' : 'card');
  }

  isCompactLayout(): boolean {
    if (this.layout === 'preview') {
      return false;
    }
    return isCompactItemType(this.item.type);
  }

  getPreviewUrl(): string | null {
    if (!this.item.image) {
      return null;
    }
    const [path, query] = this.item.image.split('?');
    const withPreview = path.endsWith('/preview') ? path : `${path}/preview`;
    const resolved = query ? `${withPreview}?${query}` : withPreview;
    return this.iotHubApiService.resolveResourceUrl(resolved);
  }

  getPlaceholderIcon(): string {
    switch (this.item.type) {
      case ItemType.CALCULATED_FIELD:
        return this.item.icon
          || cfTypeIcons.get(this.item.dataDescriptor?.cfType)
          || getItemTypeIcon(ItemType.CALCULATED_FIELD);
      case ItemType.ALARM_RULE:
        return this.item.icon || getItemTypeIcon(ItemType.ALARM_RULE);
      case ItemType.RULE_CHAIN:
        return this.item.icon
          || (this.item.dataDescriptor?.ruleChainType === 'EDGE'
                ? 'router'
                : (this.item.dataDescriptor?.ruleChainType === 'CORE'
                    ? 'device_hub'
                    : getItemTypeIcon(ItemType.RULE_CHAIN)));
      default:
        return getItemTypeIcon(this.item.type);
    }
  }

  getSubtypeLabel(): string {
    switch (this.item.type) {
      case ItemType.WIDGET: {
        const wt = this.item.dataDescriptor?.widgetType;
        const key = wt ? widgetTypeTranslations.get(wt) : null;
        return key ? this.translate.instant(key) : wt || '';
      }
      case ItemType.CALCULATED_FIELD:
      case ItemType.ALARM_RULE: {
        const cfType = this.item.dataDescriptor?.cfType;
        const key = cfType ? cfTypeTranslations.get(cfType) : null;
        return key ? this.translate.instant(key) : cfType || '';
      }
      case ItemType.RULE_CHAIN: {
        const rcType = this.item.dataDescriptor?.ruleChainType;
        const key = rcType ? ruleChainTypeTranslations.get(rcType) : null;
        return key ? this.translate.instant(key) : rcType || '';
      }
      default:
        return '';
    }
  }

  isInstalled(): boolean {
    return !!this.installedItem;
  }

  isSameVersion(): boolean {
    return this.installedItem?.itemVersionId === this.item.id;
  }

  onCardClick(): void {
    this.cardClick.emit(this.item);
  }

  onInstallClick(event: MouseEvent): void {
    event.stopPropagation();
    this.installClick.emit(this.item);
  }

  onAddClick(event: MouseEvent): void {
    event.stopPropagation();
    this.addClick.emit(this.item);
  }

  onUpdateClick(event: MouseEvent): void {
    event.stopPropagation();
    this.updateClick.emit(this.item);
  }

  onDeleteClick(event: MouseEvent): void {
    event.stopPropagation();
    this.deleteClick.emit(this.item);
  }

  hasInstallGuide(): boolean {
    return !!this.installedItem && this.installedItem.itemType === 'DEVICE';
  }

  onGuideClick(event: MouseEvent): void {
    event.stopPropagation();
    this.guideClick.emit(this.item);
  }

  onCreatorClick(event: Event): void {
    event.stopPropagation();
    this.creatorClick.emit(this.item.creatorId);
  }

}
