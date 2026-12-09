// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { MatDialog } from '@angular/material/dialog';
import { TranslateService } from '@ngx-translate/core';
import { catchError, concat, EMPTY, map, merge, Observable, of, Subject, switchMap, takeWhile, tap, timer } from 'rxjs';
import { EdgeProfileService } from '@core/http/edge-profile.service';
import { JobService } from '@core/http/job.service';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { RequestConfig } from '@core/http/http-utils';
import {
  EdgeProfileApplyOp,
  edgeProfileApplyOpTranslations,
  isJobReprocessable,
  Job,
  JobStatus,
  processTask,
  workingTask
} from '@shared/models/job.models';
import { Operation, Resource } from '@shared/models/security.models';
import { EntityType } from '@shared/models/entity-type.models';
import {
  CancelTaskDialogComponent,
  CancelTaskDialogData
} from '@home/components/task/cancel-task-dialog.component';

const BACKGROUND_REQUEST: RequestConfig = {ignoreLoading: true, ignoreErrors: true};

@Component({
  selector: 'tb-edge-profile-job-status',
  templateUrl: './edge-profile-job-status.component.html',
  styleUrls: ['./edge-profile-job-status.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: false
})
export class EdgeProfileJobStatusComponent {

  readonly edgeProfileId = input<string>();

  readonly JobStatus = JobStatus;
  readonly isJobReprocessable = isJobReprocessable;
  readonly hasWritePermission = inject(UserPermissionsService).hasGenericPermission(Resource.JOB, Operation.WRITE);

  readonly job = signal<Job | null>(null);
  readonly working = computed(() => {
    const job = this.job();
    return !!job && workingTask.includes(job.status);
  });
  readonly processed = computed(() => {
    const job = this.job();
    return job ? processTask(job.result) : 0;
  });
  readonly total = computed(() => this.job()?.result?.totalCount ?? 0);
  readonly progress = computed(() => this.total() ? Math.round(this.processed() / this.total() * 100) : 0);
  readonly opLabel = computed(() => {
    const op = this.job()?.configuration?.op as EdgeProfileApplyOp;
    return op ? this.translate.instant(edgeProfileApplyOpTranslations.get(op)) : '';
  });
  readonly taskManagerQueryParams = computed(() => ({
    entityId: encodeURIComponent(JSON.stringify({entityType: EntityType.EDGE_PROFILE, id: this.edgeProfileId()}))
  }));

  private readonly edgeProfileService = inject(EdgeProfileService);
  private readonly jobService = inject(JobService);
  private readonly translate = inject(TranslateService);
  private readonly dialog = inject(MatDialog);
  private readonly refresh$ = new Subject<void>();

  constructor() {
    const idChange$ = toObservable(this.edgeProfileId).pipe(tap(() => this.job.set(null)));
    merge(idChange$, this.refresh$.pipe(map(() => this.edgeProfileId())))
      .pipe(
        switchMap(edgeProfileId => edgeProfileId ? this.watchLatestJob(edgeProfileId) : of(null)),
        takeUntilDestroyed()
      )
      .subscribe(job => this.job.set(job));
  }

  refresh(): void {
    this.refresh$.next();
  }

  retry(): void {
    this.jobService.reprocessJob(this.job().id.id, {ignoreLoading: true}).subscribe(() => this.refresh());
  }

  cancel(): void {
    const jobId = this.job().id.id;
    this.dialog.open<CancelTaskDialogComponent, CancelTaskDialogData, boolean>(CancelTaskDialogComponent, {
      disableClose: true,
      data: {
        title: this.translate.instant('task.cancel-task-edge-profile-apply-title'),
        message: this.translate.instant('task.cancel-task-edge-profile-apply-text')
      },
      panelClass: ['tb-fullscreen-dialog']
    }).afterClosed().subscribe(result => {
      if (result) {
        this.jobService.cancelJob(jobId, {ignoreLoading: true}).subscribe(() => this.refresh());
      }
    });
  }

  private watchLatestJob(edgeProfileId: string): Observable<Job | null> {
    return this.edgeProfileService.getLatestEdgeProfileJob(edgeProfileId, BACKGROUND_REQUEST).pipe(
      catchError(() => of(null)),
      switchMap(job => job && workingTask.includes(job.status) ? concat(of(job), this.pollJob(job.id.id)) : of(job))
    );
  }

  private pollJob(jobId: string): Observable<Job> {
    return timer(1000, 2000).pipe(
      // a failed poll skips one tick instead of ending the polling with the job stuck at its last progress
      switchMap(() => this.jobService.getJobById(jobId, BACKGROUND_REQUEST).pipe(catchError(() => EMPTY))),
      takeWhile(job => workingTask.includes(job.status), true)
    );
  }
}
