/** Shapes of the backend's /api/household responses (backend HouseholdDtos). */
export interface Member {
  id: number;
  displayName: string;
}

export interface Household {
  id: number;
  name: string;
  timeZone: string;
  /** Uppercase, no separators; shown with formatInviteCode. */
  inviteCode: string;
  members: Member[];
}

/** "Sam Lee" → "Sam": how an assignee is shown on the week (BILLIAMVT-64). */
export function firstName(displayName: string): string {
  return displayName.trim().split(/\s+/)[0] ?? displayName;
}

/** "Pat", "Pat & Sam", "Pat, Sam & Alex": several people on one job (BILLIAMVT-77). */
export function joinNames(names: readonly string[]): string {
  if (names.length <= 1) {
    return names[0] ?? '';
  }
  return `${names.slice(0, -1).join(', ')} & ${names[names.length - 1]}`;
}

/** Member ids with this one added, or taken out if it was there: a ticked or unticked box (BILLIAMVT-77). */
export function toggled(ids: readonly number[], id: number): number[] {
  return ids.includes(id) ? ids.filter((x) => x !== id) : [...ids, id];
}

/** The first names of these members, joined; '' for none. */
export function firstNames(members: readonly Member[]): string {
  return joinNames(members.map((m) => firstName(m.displayName)));
}
