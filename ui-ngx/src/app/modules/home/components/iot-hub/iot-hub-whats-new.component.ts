// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { afterNextRender, ChangeDetectionStrategy, Component, computed, inject, Injector, input, signal } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { Observable, of } from 'rxjs';
import { catchError, map, switchMap } from 'rxjs/operators';
import { IotHubApiService } from '@core/http/iot-hub-api.service';
import { MpItemChangelogEntry, MpItemVersionView } from '@shared/models/iot-hub/iot-hub-version.models';
import { isEqual } from '@core/utils';
import { compareVersions } from '@home/components/iot-hub/iot-hub-utils';

// list: the item dialog. box: the update confirmation. sections: the first step of the device update.
type WhatsNewLayout = 'list' | 'box' | 'sections';

interface ChangelogRequest {
  itemId: string;
  installedVersion: string;
  target: string;
}

let nextId = 0;

/**
 * The changelog of every version after the installed one, newest first. An IoT Hub that can't give the list
 * shows the new version's own changelog.
 */
@Component({
  selector: 'tb-iot-hub-whats-new',
  standalone: false,
  templateUrl: './iot-hub-whats-new.component.html',
  styleUrls: ['./iot-hub-whats-new.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class TbIotHubWhatsNewComponent {

  private readonly iotHubApiService = inject(IotHubApiService);
  private readonly injector = inject(Injector);

  readonly layout = input<WhatsNewLayout>('list');
  readonly itemId = input<string>();
  readonly installedVersion = input<string>();
  // The new version, with its own changelog for an IoT Hub that can't give the list. It may arrive after the list.
  readonly item = input<MpItemVersionView>();
  readonly targetVersion = input<string>();

  private readonly target = computed(() => this.targetVersion() || this.item()?.version);

  private readonly request = computed<ChangelogRequest | null>(() => {
    const itemId = this.itemId();
    const installedVersion = this.installedVersion();
    const target = this.target();
    return itemId && installedVersion && target ? { itemId, installedVersion, target } : null;
  }, { equal: isEqual });

  // null when the IoT Hub can't give the list, undefined while it loads
  private readonly changelog = toSignal(toObservable(this.request).pipe(
    switchMap(request => this.loadChangelog(request))
  ));

  readonly entries = computed<MpItemChangelogEntry[] | undefined>(() => {
    const changelog = this.changelog();
    if (changelog !== null) {
      return changelog;
    }
    const ownChangelog = this.item()?.changelog;
    return ownChangelog?.trim() ? [{ version: this.target(), changes: ownChangelog }] : [];
  });

  private readonly expanded = signal<ReadonlySet<string>>(new Set());

  // Names each Show more after its version, as several can be on one screen
  private readonly idPrefix = `tb-whats-new-${nextId++}`;

  versionId(entry: MpItemChangelogEntry): string {
    return `${this.idPrefix}-${entry.version}`;
  }

  isExpanded(entry: MpItemChangelogEntry): boolean {
    return this.expanded().has(entry.version);
  }

  expand(entry: MpItemChangelogEntry): void {
    if (!this.isExpanded(entry)) {
      this.toggle(entry);
    }
  }

  /** Show less sits below the text, so folding a long entry would leave the button above the visible area. */
  onToggleClick(entry: MpItemChangelogEntry, event: Event): void {
    const button = event.currentTarget as HTMLElement;
    this.toggle(entry);
    if (!this.isExpanded(entry)) {
      afterNextRender(() => button.scrollIntoView({ block: 'nearest' }), { injector: this.injector });
    }
  }

  private toggle(entry: MpItemChangelogEntry): void {
    this.expanded.update(expanded => {
      const next = new Set(expanded);
      if (!next.delete(entry.version)) {
        next.add(entry.version);
      }
      return next;
    });
  }

  // Past about six lines in the list and three in the confirm dialog; the wizard step shows them whole
  isLong(entry: MpItemChangelogEntry): boolean {
    const changes = entry.changes?.trim() ?? '';
    switch (this.layout()) {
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

  private loadChangelog(request: ChangelogRequest | null): Observable<MpItemChangelogEntry[] | null> {
    if (!request) {
      return of([]);
    }
    return this.iotHubApiService.getItemChangelog(request.itemId, request.installedVersion,
      { ignoreLoading: true, ignoreErrors: true }).pipe(
      map(entries => entries.filter(e => compareVersions(e.version, request.target) <= 0)),
      catchError(() => of(null))
    );
  }
}
