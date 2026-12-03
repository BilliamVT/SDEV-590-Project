import { TaskColor } from '../task/task-colors';

/** A one-off item waiting in the backlog, not yet on a day (BILLIAMVT-23). */
export interface BacklogItem {
  id: number;
  name: string;
  estimatedMinutes: number | null;
  /** Who it's for, empty for Anyone; its day follows it once scheduled (BILLIAMVT-64, BILLIAMVT-77) */
  assigneeIds: number[];
  /** The item's color, or null (BILLIAMVT-65) */
  color: TaskColor | null;
  /** Who has it in progress, or null; it stays started once put on a day (BILLIAMVT-78) */
  startedById: number | null;
}

export interface CreateItemRequest {
  name: string;
  estimatedMinutes?: number;
  /** Straight onto this day instead of the backlog (BILLIAMVT-59) */
  date?: string;
  /** Household members (BILLIAMVT-77); left out for Anyone */
  assigneeIds?: number[];
  /** Left out for none (BILLIAMVT-65) */
  color?: TaskColor;
}
