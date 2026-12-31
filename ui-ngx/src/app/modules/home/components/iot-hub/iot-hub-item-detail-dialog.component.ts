// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { Component, Inject, Type } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialog, MatDialogRef } from '@angular/material/dialog';
import { Router } from '@angular/router';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { DialogComponent } from '@shared/components/dialog.component';
import { MpItemVersionView, cfTypeTranslations, cfTypeIcons, ruleChainTypeTranslations, widgetTypeTranslations, NodeInfo } from '@shared/models/iot-hub/iot-hub-version.models';
import { getItemTypeIcon, isCompactItemType, ItemType, itemTypeTranslations } from '@shared/models/iot-hub/iot-hub-item.models';
import { getInstalledItemUrl, IotHubInstalledItem } from '@shared/models/iot-hub/iot-hub-installed-item.models';
import { IotHubApiService } from '@core/http/iot-hub-api.service';
import { PageLink } from '@shared/models/page/page-link';
import { EMPTY, expand, reduce, takeUntil } from 'rxjs';
import { TranslateService } from '@ngx-translate/core';
import { SolutionInstallDialogComponent } from '@home/components/iot-hub/solution-install-dialog.component';
import { SolutionTemplateInstalledItemDescriptor } from '@shared/models/iot-hub/iot-hub-installed-item.models';
import { IotHubActionsService } from '@home/components/iot-hub/iot-hub-actions.service';
import {
  compareVersions,
  iotHubItemActionLabel,
  iotHubItemActionMode,
  isBuiltInItem
} from '@home/components/iot-hub/iot-hub-utils';

export type IotHubItemDetailDialogMode = 'default' | 'add';

export interface IotHubItemDetailDialogData {
  item: MpItemVersionView;
  installedItem?: IotHubInstalledItem;
  installedItemsCount?: number;
  mode?: IotHubItemDetailDialogMode;
  showCreator?: boolean;
  preview?: boolean;
}

@Component({
  selector: 'tb-iot-hub-item-detail-dialog',
  standalone: false,
  templateUrl: './iot-hub-item-detail-dialog.component.html',
  styleUrls: ['./iot-hub-item-detail-dialog.component.scss']
})
export class TbIotHubItemDetailDialogComponent extends DialogComponent<TbIotHubItemDetailDialogComponent> {

  readonly ItemType = ItemType;
  item: MpItemVersionView;
  mode: IotHubItemDetailDialogMode;
  showCreator: boolean;
  preview: boolean;
  typeTranslations = itemTypeTranslations;
  readmeContent: string = '';
  installedItem?: IotHubInstalledItem;
  installedItemsCount = 0;
  oldestOutdatedVersion: string | null = null;
  carouselImages: string[] = [];
  // Pauses carousel autoplay, so the slide behind the open image stays the one it zooms back to
  lightboxOpen = false;
  carouselIndex = 0;
  // Built-in marker rides on the version line rather than as a standalone badge.
  versionLabel: string;

  constructor(
    protected store: Store<AppState>,
    protected router: Router,
    protected dialogRef: MatDialogRef<TbIotHubItemDetailDialogComponent>,
    @Inject(MAT_DIALOG_DATA) public data: IotHubItemDetailDialogData,
    private dialog: MatDialog,
    private translate: TranslateService,
    private iotHubApiService: IotHubApiService,
    private iotHubActions: IotHubActionsService
  ) {
    super(store, router, dialogRef);
    this.item = data.item;
    this.mode = data.mode || 'default';
    this.showCreator = data.showCreator !== false;
    this.preview = data.preview === true;
    this.installedItem = data.installedItem;
    this.installedItemsCount = data.installedItemsCount || 0;
    this.versionLabel = isBuiltInItem(this.item)
      ? `v ${this.item.version} | ${this.translate.instant('iot-hub.built-in')}`
      : `v ${this.item.version}`;
    this.buildCarouselImages();
    this.loadReadme();
    this.loadOutdatedInstalls();
  }

  /**
   * A device is installed once per connected device, so the dialog gets only their count:
   * What's new starts from the oldest of them that is behind this version.
   */
  private loadOutdatedInstalls(): void {
    if (this.installedItem || !this.installedItemsCount || this.preview) {
      return;
    }
    // Only the installs on another version, which the server filters: usually one page or none
    const config = { ignoreLoading: true, ignoreErrors: true };
    const otherVersions = { [this.item.itemId]: this.item.id as string };
    let pageIndex = 0;
    this.iotHubApiService.getInstalledItemsWithUpdates(new PageLink(100), null, otherVersions, config).pipe(
      expand(page => page.hasNext
        ? this.iotHubApiService.getInstalledItemsWithUpdates(new PageLink(100, ++pageIndex), null, otherVersions, config)
        : EMPTY),
      reduce((versions, page) => versions.concat(page.data.map(installed => installed.version)), [] as string[]),
      // Closing stops the walk, and nothing is written to the closed dialog
      takeUntil(this.dialogRef.afterClosed())
    ).subscribe({
      next: versions => {
        this.oldestOutdatedVersion = versions
          .filter(version => !!version && compareVersions(version, this.item.version) < 0)
          .sort(compareVersions)[0] ?? null;
      },
      error: () => {}
    });
  }

  // The counter and the separator that would otherwise dangle next to it share this boolean.
  get showInstallCount(): boolean {
    return !isBuiltInItem(this.item);
  }

  get actionLabel(): string {
    return iotHubItemActionLabel(this.item, this.mode === 'add' ? 'add' : 'detail');
  }

  isCompactLayout(): boolean {
    return isCompactItemType(this.item.type);
  }

  getPreviewUrl(): string | null {
    return this.item.image ? this.iotHubApiService.resolveResourceUrl(this.item.image) : null;
  }

  getCreatorAvatarUrl(): string | null {
    return this.item.creatorAvatarUrl ? this.iotHubApiService.resolveResourceUrl(this.item.creatorAvatarUrl) : null;
  }

  getTypeLabel(): string {
    const key = this.typeTranslations.get(this.item.type);
    return key ? this.translate.instant(key) : '';
  }

  getTypeIcon(): string {
    return getItemTypeIcon(this.item.type);
  }

  getCompactIcon(): string {
    if (this.item.icon) {
      return this.item.icon;
    }
    if (this.item.type === ItemType.CALCULATED_FIELD) {
      const cfType = this.item.dataDescriptor?.cfType;
      return cfTypeIcons.get(cfType) || getItemTypeIcon(ItemType.CALCULATED_FIELD);
    }
    if (this.item.type === ItemType.ALARM_RULE) {
      return getItemTypeIcon(ItemType.ALARM_RULE);
    }
    switch (this.item.dataDescriptor?.ruleChainType) {
      case 'CORE': return 'device_hub';
      case 'EDGE': return 'router';
      default: return getItemTypeIcon(ItemType.RULE_CHAIN);
    }
  }

  getCompactSubtypeLabel(): string {
    if (this.item.type === ItemType.CALCULATED_FIELD || this.item.type === ItemType.ALARM_RULE) {
      const cfType = this.item.dataDescriptor?.cfType;
      const key = cfType ? cfTypeTranslations.get(cfType) : null;
      return key ? this.translate.instant(key) : cfType || '';
    }
    const rcType = this.item.dataDescriptor?.ruleChainType;
    const key = rcType ? ruleChainTypeTranslations.get(rcType) : null;
    return key ? this.translate.instant(key) : rcType || '';
  }

  getSubtypeLabel(): string {
    switch (this.item.type) {
      case ItemType.CALCULATED_FIELD:
      case ItemType.ALARM_RULE:
      case ItemType.RULE_CHAIN:
        return this.getCompactSubtypeLabel();
      case ItemType.WIDGET: {
        const wt = this.item.dataDescriptor?.widgetType;
        const key = wt ? widgetTypeTranslations.get(wt) : null;
        return key ? this.translate.instant(key) : '';
      }
      default:
        return '';
    }
  }

  getNodes(): NodeInfo[] {
    return this.item.dataDescriptor?.nodes || [];
  }

  isInstalled(): boolean {
    return this.installedItem != null;
  }

  /** The version's own changelog, under the readme: What's new replaces it. */
  shouldShowChangelog(): boolean {
    if (this.whatsNewSince) {
      return false;
    }
    const changelog = this.item.changelog?.trim();
    return !!changelog && changelog !== 'Initial release';
  }

  /**
   * The installed version What's new starts from: this install's, or the oldest outdated device's. Null when the
   * installed version isn't older by number, as the IoT Hub then has no versions after it.
   */
  get whatsNewSince(): string | null {
    if (!this.hasUpdate()) {
      return this.oldestOutdatedVersion;
    }
    const installedVersion = this.installedItem.version;
    return installedVersion && compareVersions(installedVersion, this.item.version) < 0 ? installedVersion : null;
  }

  hasUpdate(): boolean {
    return this.installedItem != null
      && this.installedItem.itemVersionId !== this.item.id;
  }

  /** The tracking row keeps the item's current name; a version keeps the one it was published under. */
  get itemTitle(): string {
    return this.installedItem?.itemVersionId === this.item.id ? this.installedItem.itemName : this.item.name;
  }

  /** Runs whatever the item's action mode calls for: open the local copy, connect, or install. */
  runPrimaryAction(): void {
    if (iotHubItemActionMode(this.item) === 'connect') {
      this.installDevice();
    } else {
      this.install();
    }
  }

  /**
   * For a built-in item this opens the local copy (the dialog closes itself on navigation) and only
   * installs if that copy no longer exists — `IotHubActionsService.installItem` owns that decision.
   */
  install(): void {
    this.iotHubActions.installItem(this.item).subscribe(result => {
      if (result === 'installed') {
        this.dialogRef.close('installed');
      }
    });
  }

  installDevice(): void {
    this.iotHubActions.installDevice(this.item).subscribe(result => {
      if (result === 'installed') {
        this.dialogRef.close('installed');
      }
    });
  }

  updateItem(): void {
    this.iotHubActions.updateItem(this.installedItem, this.item.version, this.item.id as string, this.item).subscribe(result => {
      if (result === 'updated') {
        this.dialogRef.close('updated');
      }
    });
  }

  navigateToCreator(): void {
    this.dialogRef.close();
    void this.router.navigate(['/iot-hub/creator', this.item.creatorId]);
  }

  openEntityDetails(): void {
    const url = getInstalledItemUrl(this.installedItem?.descriptor);
    if (url) {
      this.dialogRef.close();
      void this.router.navigateByUrl(url);
    }
  }

  openSolutionInstructions(): void {
    const descriptor = this.installedItem?.descriptor;
    if (descriptor?.type === 'SOLUTION_TEMPLATE') {
      this.dialog.open(SolutionInstallDialogComponent, {
        disableClose: true,
        autoFocus: false,
        panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
        data: {
          descriptor: descriptor as SolutionTemplateInstalledItemDescriptor,
          instructions: true
        }
      });
    }
  }

  deleteItem(): void {
    this.iotHubActions.deleteItem(this.installedItem).subscribe(deleted => {
      if (deleted) {
        this.dialogRef.close('deleted');
      }
    });
  }

  addItem(): void {
    this.dialogRef.close({ action: 'add', item: this.item });
  }

  openInstalledItemsDialog(): void {
    this.iotHubActions.openInstalledItems(this.item).subscribe();
  }

  hasDetails(): boolean {
    if (this.getSubtypeLabel()) {
      return true;
    }
    if (this.item.useCases?.length) {
      return true;
    }
    if (this.item.type === ItemType.DEVICE) {
      return !!this.item.dataDescriptor?.hardwareType || !!this.item.dataDescriptor?.connectivity?.length;
    }
    return !!this.item.categories?.length;
  }

  goToPrevSlide(): void {
    this.carouselIndex = (this.carouselIndex - 1 + this.carouselImages.length) % this.carouselImages.length;
  }

  goToNextSlide(): void {
    this.carouselIndex = (this.carouselIndex + 1) % this.carouselImages.length;
  }

  close(): void {
    this.dialogRef.close();
  }

  // The item image leads, screenshots follow; a single entry renders as the plain preview image
  private buildCarouselImages(): void {
    if (this.isCompactLayout()) {
      return;
    }
    const urls: string[] = [];
    const previewUrl = this.getPreviewUrl();
    if (previewUrl) {
      urls.push(previewUrl);
    }
    // Skip the screenshot the preview already shows; by id, since item.image may carry a suffix
    const previewResourceId = this.item.image?.match(/\/api\/resources\/([^/?#]+)/)?.[1];
    for (const resource of this.item.resources || []) {
      if (resource.type === 'SCREENSHOT' && resource.id !== previewResourceId) {
        urls.push(this.resourceUrl(resource.id));
      }
    }
    if (!urls.length) {
      // Same order as resolveIotHubItemImageUrl: image, screenshot, then a single icon stand-in
      const icon = this.item.resources?.find(resource => resource.type === 'ICON');
      if (icon) {
        urls.push(this.resourceUrl(icon.id));
      }
    }
    this.carouselImages = urls;
  }

  private resourceUrl(id: string): string {
    return this.iotHubApiService.resolveResourceUrl(`/api/resources/${id}`);
  }

  private loadReadme(): void {
    const versionId = this.item.id as string;
    this.iotHubApiService.getVersionReadme(versionId, { ignoreLoading: true }).subscribe(
      content => this.readmeContent = content
    );
  }

}
