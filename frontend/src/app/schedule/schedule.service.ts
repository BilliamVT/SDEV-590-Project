import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { environment } from '../../environments/environment';
import { OccurrenceStatus, RollForwardResult, Schedule, ScheduledOccurrence } from './schedule.models';

/** The household's schedule; the backend generates occurrences as needed (BILLIAMVT-38). */
@Injectable({ providedIn: 'root' })
export class ScheduleService {
  private readonly http = inject(HttpClient);

  /** Dates are yyyy-mm-dd and inclusive. */
  between(from: string, to: string): Observable<Schedule> {
    return this.http.get<Schedule>(`${environment.apiUrl}/api/schedule`, { params: { from, to } });
  }

  /** Done, skipped, or PENDING to undo; returns the updated occurrence (BILLIAMVT-25). */
  changeStatus(id: number, status: OccurrenceStatus, doneByIds?: number[]): Observable<ScheduledOccurrence> {
    // doneByIds: everyone who did it (BILLIAMVT-75, BILLIAMVT-77); left out for the caller alone
    const body = doneByIds !== undefined ? { status, doneByIds } : { status };
    return this.http.put<ScheduledOccurrence>(`${environment.apiUrl}/api/occurrences/${id}/status`, body);
  }

  /** Moves one day of a task to another day, yyyy-mm-dd; returns it (BILLIAMVT-27, 56). */
  /** Moves these overdue days to today, skipping any that would double up a task (BILLIAMVT-62). */
  rollForward(ids: number[]): Observable<RollForwardResult> {
    return this.http.post<RollForwardResult>(`${environment.apiUrl}/api/occurrences/roll-forward`, { ids });
  }

  /** Undo for rollForward: moved days go back to their dates, skipped ones are pending again. */
  undoRollForward(moved: { id: number; date: string }[], skipped: number[]): Observable<RollForwardResult> {
    return this.http.post<RollForwardResult>(`${environment.apiUrl}/api/occurrences/roll-forward/undo`, { moved, skipped });
  }

  move(id: number, date: string): Observable<ScheduledOccurrence> {
    return this.http.put<ScheduledOccurrence>(`${environment.apiUrl}/api/occurrences/${id}/date`, { date });
  }

  /** Gives one day its own assignee, or Anyone with null; returns it (BILLIAMVT-64). */
  /** Empty for Anyone (BILLIAMVT-64, several since BILLIAMVT-77) */
  assign(id: number, assigneeIds: number[]): Observable<ScheduledOccurrence> {
    return this.http.put<ScheduledOccurrence>(`${environment.apiUrl}/api/occurrences/${id}/assignee`, { assigneeIds });
  }

  /** Clears one day's own assignee, so it follows its task again; returns it (BILLIAMVT-64, Undo). */
  followTask(id: number): Observable<ScheduledOccurrence> {
    return this.http.delete<ScheduledOccurrence>(`${environment.apiUrl}/api/occurrences/${id}/assignee`);
  }

  /** Marks a day in progress by me; returns it (BILLIAMVT-78). 409 if someone else started it. */
  start(id: number): Observable<ScheduledOccurrence> {
    return this.http.put<ScheduledOccurrence>(`${environment.apiUrl}/api/occurrences/${id}/progress`, {});
  }

  /** Not in progress any more; returns it (BILLIAMVT-78, and Undo for start). */
  stop(id: number): Observable<ScheduledOccurrence> {
    return this.http.delete<ScheduledOccurrence>(`${environment.apiUrl}/api/occurrences/${id}/progress`);
  }

  /** Deletes one occurrence for good (BILLIAMVT-25). */
  delete(id: number): Observable<void> {
    return this.http.delete<void>(`${environment.apiUrl}/api/occurrences/${id}`);
  }
}
