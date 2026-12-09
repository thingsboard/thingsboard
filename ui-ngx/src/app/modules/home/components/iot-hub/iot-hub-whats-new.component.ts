// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
import { Component, Input, OnChanges } from '@angular/core';
import { Observable, of } from 'rxjs';
import { catchError, map } from 'rxjs/operators';
import { IotHubApiService } from '@core/http/iot-hub-api.service';
import { typeSegment } from '@home/pages/iot-hub/iot-hub-deep-link.utils';
import { MpItemChangelogEntry, MpItemVersionView } from '@shared/models/iot-hub/iot-hub-version.models';
import { compareVersions } from '@home/components/iot-hub/iot-hub-utils';

// list: the item dialog. box: the update confirmation. sections: the first step of the device update.
export type WhatsNewLayout = 'list' | 'box' | 'sections';

interface WhatsNewEntry extends MpItemChangelogEntry {
  expanded: boolean;
}

/**
 * What an update brings: the changelog of every version after the installed one, newest first. An IoT Hub
 * that can't give the list shows the new version's own changelog, as before.
 */
@Component({
  selector: 'tb-iot-hub-whats-new',
  standalone: false,
  templateUrl: './iot-hub-whats-new.component.html',
  styleUrls: ['./iot-hub-whats-new.component.scss']
})
export class TbIotHubWhatsNewComponent implements OnChanges {

  @Input() layout: WhatsNewLayout = 'list';
  @Input() itemId: string;
  @Input() installedVersion: string;
  // The new version, with its own changelog for an IoT Hub that can't give the list
  @Input() item: MpItemVersionView;
  @Input() targetVersion: string;

  entries$: Observable<WhatsNewEntry[]>;
  // What the list was asked for: the item arriving later (the update dialog loads it) doesn't ask again
  private requested: string;

  constructor(private iotHubApiService: IotHubApiService) {}

  ngOnChanges(): void {
    const target = this.targetVersion || this.item?.version;
    const request = `${this.itemId}|${this.installedVersion}|${target}`;
    if (request === this.requested) {
      return;
    }
    this.requested = request;
    if (!this.itemId || !this.installedVersion || !target) {
      this.entries$ = of([]);
      return;
    }
    this.entries$ = this.iotHubApiService.getItemChangelog(this.itemId, this.installedVersion,
      { ignoreLoading: true, ignoreErrors: true }).pipe(
      map(entries => entries.filter(e => compareVersions(e.version, target) <= 0)),
      // An older IoT Hub has no list: the new version's own changelog, or nothing if it has none
      catchError(() => of(this.item?.changelog?.trim()
        ? [{ version: target, changes: this.item.changelog }]
        : [])),
      map(entries => entries.map(e => ({ ...e, expanded: false })))
    );
  }

  get historyUrl(): string | null {
    const category = this.item ? typeSegment(this.item.type) : undefined;
    return category && this.item?.listingSlug
      ? `https://thingsboard.io/iot-hub/${category}/${this.item.listingSlug}/#iot-hub-version-history`
      : null;
  }

  // Longer changes fold under Show more: past about six lines in the list, three in the confirm dialog.
  // The wizard step has the room to show them whole.
  isLong(entry: MpItemChangelogEntry): boolean {
    const changes = entry.changes?.trim() ?? '';
    switch (this.layout) {
      case 'list':
        return changes.split('\n').length > 6 || changes.length > 480;
      case 'box':
        return changes.split('\n').length > 3 || changes.length > 240;
      default:
        return false;
    }
  }

  hasChanges(entry: MpItemChangelogEntry): boolean {
    return !!entry.changes?.trim();
  }
}
