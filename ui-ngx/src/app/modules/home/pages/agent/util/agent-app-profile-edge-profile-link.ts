// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { DestroyRef } from '@angular/core';
import { AbstractControl } from '@angular/forms';
import { EMPTY, Observable, Subscription } from 'rxjs';
import { switchMap, tap } from 'rxjs/operators';
import { AgentService } from '@core/http/agent.service';
import { AgentApplicationType, AgentAppProfile } from '@shared/models/agent.models';
import { EdgeProfileInfo } from '@shared/models/edge-profile.models';
import { EdgeProfileId } from '@shared/models/id/edge-profile-id';

export class AgentAppProfileEdgeProfileLink {

  private loaded = true;
  // the default profile shown in place of an empty link; saving it untouched keeps the link empty
  private defaulted = false;
  private loading: Subscription;

  constructor(private readonly control: AbstractControl,
              private readonly agentService: AgentService,
              private readonly defaultEdgeProfile$: Observable<EdgeProfileInfo | null>,
              destroyRef: DestroyRef,
              private readonly onUpdate: () => void = () => {}) {
    destroyRef.onDestroy(() => this.loading?.unsubscribe());
  }

  load(profile: AgentAppProfile | null) {
    this.loading?.unsubscribe();
    this.control.patchValue(null, {emitEvent: false});
    this.loaded = true;
    this.defaulted = false;
    if (!profile?.id?.id || profile.appType !== AgentApplicationType.EDGE) {
      return;
    }
    this.loaded = false;
    this.loading = this.agentService.getAgentAppProfileEdgeProfileId(profile.id.id, {ignoreErrors: true}).pipe(
      tap(edgeProfileId => {
        this.loaded = true;
        this.control.patchValue(edgeProfileId ?? null, {emitEvent: false});
        this.onUpdate();
      }),
      switchMap(edgeProfileId => edgeProfileId ? EMPTY : this.defaultEdgeProfile$)
    ).subscribe({
      next: edgeProfile => {
        if (edgeProfile && !this.control.dirty) {
          this.defaulted = true;
          this.control.patchValue(new EdgeProfileId(edgeProfile.id.id), {emitEvent: false});
          this.onUpdate();
        }
      },
      error: () => {}
    });
  }

  // undefined leaves the stored link untouched, so an unread or defaulted value is never saved as a change
  requestParam(): string | undefined {
    const known = (this.loaded && !this.defaulted) || this.control.dirty;
    return known ? (this.control.value?.id ?? '') : undefined;
  }
}
