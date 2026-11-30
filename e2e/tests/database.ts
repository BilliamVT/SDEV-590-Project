import { Client } from 'pg';

/**
 * Direct access to the test database, for states the app can't create in a test run (BILLIAMVT-62),
 * such as a day that's already overdue: every new day starts today or later, and the app refuses
 * to move a day into the past.
 *
 * Locally that's the docker-compose Postgres; in CI, the e2e job's Postgres service (E2E_DATABASE_URL).
 * It refuses any other host, so it can never touch production.
 */
const url = process.env['E2E_DATABASE_URL'] ?? 'postgres://housework:housework@localhost:5432/housework';
const ALLOWED_HOSTS = ['localhost', '127.0.0.1', 'postgres'];

async function withDatabase<T>(run: (client: Client) => Promise<T>): Promise<T> {
  const host = new URL(url).hostname;
  if (!ALLOWED_HOSTS.includes(host)) {
    throw new Error(`The e2e database helper only works on a local test database, not ${host}`);
  }
  const client = new Client({ connectionString: url });
  await client.connect();
  try {
    return await run(client);
  } finally {
    await client.end();
  }
}

/**
 * Moves a task's day from `fromDaysAhead` days after the household's today to `toDaysAgo` days
 * before it, as if it had been missed; it shows as overdue. Dates are in the household's time zone,
 * as in the app. Returns the day's id.
 */
export async function makeOverdue(household: string, task: string, fromDaysAhead: number, toDaysAgo: number): Promise<number> {
  return withDatabase(async (client) => {
    const result = await client.query<{ id: string }>(
      `update occurrence o
         set scheduled_date = (now() at time zone h.time_zone)::date - $4::int,
             original_date = (now() at time zone h.time_zone)::date - $4::int
         from task t join household h on h.id = t.household_id
        where o.task_id = t.id and h.name = $1 and t.name = $2
          and o.scheduled_date = (now() at time zone h.time_zone)::date + $3::int
        returning o.id`,
      [household, task, fromDaysAhead, toDaysAgo],
    );
    if (result.rowCount !== 1) {
      throw new Error(`Expected one day of ${task} in ${household}, ${fromDaysAhead} days ahead; found ${result.rowCount}`);
    }
    return Number(result.rows[0].id);
  });
}

/** Whether the household's today is a Sunday, the first day of the app's week. */
export async function householdTodayIsSunday(household: string): Promise<boolean> {
  return withDatabase(async (client) => {
    const result = await client.query<{ dow: number }>(
      `select extract(dow from (now() at time zone time_zone))::int as dow from household where name = $1`,
      [household],
    );
    return result.rows[0].dow === 0;
  });
}

/**
 * A task's pending days, as days from the household's today (0 = today, 3 = in 3 days), in date
 * order (BILLIAMVT-63).
 */
export async function pendingDayOffsets(household: string, task: string): Promise<number[]> {
  return withDatabase(async (client) => {
    const result = await client.query<{ offset: number }>(
      `select (o.scheduled_date - (now() at time zone h.time_zone)::date)::int as offset
         from occurrence o join task t on t.id = o.task_id join household h on h.id = t.household_id
        where h.name = $1 and t.name = $2 and o.status = 'PENDING'
        order by o.scheduled_date`,
      [household, task],
    );
    return result.rows.map((row) => row.offset);
  });
}
