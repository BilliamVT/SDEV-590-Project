import { type Page, expect, test } from '@playwright/test';

import { addTask, confirmSheet, formReady, signUpWithHousehold, today } from './helpers';

/** Changes made on the Tasks page show in the week on the home page. */
test('editing, pausing, resuming and deleting a task changes the week', async ({ page }) => {
  await signUpWithHousehold(page, 'Pat');
  await addTask(page, 'Dishes', 'Every day');
  await expect(today(page).getByText('Dishes')).toBeVisible();

  const tasksPage = async () => {
    await page.getByRole('link', { name: 'Your tasks' }).click();
    await expect(page.getByRole('heading', { name: 'Your tasks' })).toBeVisible();
  };
  const week = async () => page.getByRole('link', { name: 'Back to the week' }).click();
  const row = (p: Page, name: string) => p.getByRole('listitem').filter({ hasText: name });

  // Your tasks says when each task was last done, and by whom (BILLIAMVT-26)
  await tasksPage();
  await expect(row(page, 'Dishes')).toContainText('Not done yet');
  await week();
  await today(page).getByRole('button', { name: /^Mark Dishes done/ }).click();
  await expect(today(page).getByText('Done by Pat')).toBeVisible();
  await tasksPage();
  await expect(row(page, 'Dishes')).toContainText(/Last done \w{3}, \w{3} \d{1,2} by Pat/);
  // Undone again, so pausing below clears today (a done day stays as history)
  await week();
  await today(page).getByRole('button', { name: /^Undo Dishes/ }).click();
  await expect(today(page).getByRole('button', { name: /^Mark Dishes done/ })).toBeVisible();

  // Editing the name renames today's occurrence too
  await tasksPage();
  await row(page, 'Dishes').getByRole('link', { name: 'Edit' }).click();
  // The form is filled in from the server first
  const taskName = page.getByLabel('Task', { exact: true });
  await expect(taskName).toHaveValue('Dishes');
  await taskName.fill('Wash dishes');
  await page.getByRole('button', { name: 'Save task' }).click();
  await expect(page.locator('.toast')).toContainText('Saved: Wash dishes, every day.');
  await week();
  await expect(today(page).getByText('Wash dishes')).toBeVisible();

  // Paused: off the schedule from today
  await tasksPage();
  await row(page, 'Wash dishes').getByRole('button', { name: 'Pause' }).click();
  await expect(row(page, 'Wash dishes').getByText('Paused')).toBeVisible();
  await week();
  await expect(today(page).getByText('Nothing scheduled')).toBeVisible();

  // Resumed: back from today
  await tasksPage();
  await row(page, 'Wash dishes').getByRole('button', { name: 'Resume' }).click();
  await expect(row(page, 'Wash dishes').getByText('Paused')).toBeHidden();
  await week();
  await expect(today(page).getByText('Wash dishes')).toBeVisible();

  // Deleted, after confirming: gone from the list and from today
  await tasksPage();
  await row(page, 'Wash dishes').getByRole('button', { name: 'Delete' }).click();
  await confirmSheet(page).getByRole('button', { name: 'Delete' }).click();
  await expect(page.getByText('No tasks yet. Add your first one.')).toBeVisible();
  await week();
  await expect(today(page).getByText('Nothing scheduled')).toBeVisible();
});

test('saving a new task confirms it in a toast that offers to add another (BILLIAMVT-57)', async ({ page }) => {
  await signUpWithHousehold(page, 'Pat');
  await addTask(page, 'Vacuum', 'Every day');

  const toast = page.locator('.toast');
  await expect(toast).toContainText('Saved: Vacuum, every day.');
  // Nothing stays at the top of the week
  await expect(page.locator('.notice').filter({ hasText: 'Saved' })).toHaveCount(0);

  await toast.getByRole('button', { name: /^Add another/ }).click();
  await expect(page).toHaveURL(/\/tasks\/new$/);
  await expect(toast).toBeHidden();
});

test('a task can repeat every few months or every year (BILLIAMVT-60)', async ({ page }) => {
  await signUpWithHousehold(page, 'Pat');

  // Every 6 months from the 1st of next month. Not from today: after the 28th it repeats on the
  // last day of the month, so "today" only works on some dates (it failed on Nov 29)
  const now = new Date();
  const first = new Date(now.getFullYear(), now.getMonth() + 1, 1);
  const iso = `${first.getFullYear()}-${String(first.getMonth() + 1).padStart(2, '0')}-01`;
  const firstText = first.toLocaleDateString('en-US', { weekday: 'long', month: 'short', day: 'numeric', year: 'numeric' });
  await page.getByRole('link', { name: 'Add a task' }).click();
  const taskName = page.getByLabel('Task', { exact: true });
  await formReady(taskName);
  await taskName.fill('Furnace filter');
  await page.getByLabel('Repeats').selectOption({ label: 'Every few months' });
  await page.getByLabel('Every how many months?').fill('6');
  await page.getByLabel('Starting').fill(iso);
  await expect(page.locator('.preview')).toHaveText(`First time: ${firstText}, then every 6 months.`);
  await page.getByRole('button', { name: 'Save task' }).click();
  await expect(page.locator('.toast')).toContainText('Saved: Furnace filter, every 6 months on the 1st.');

  await addTask(page, 'Gutters', 'Every year');
  await expect(page.locator('.toast')).toContainText(/Saved: Gutters, every year on (\w{3} \d{1,2}|the last day of February)\./);

  // Editing opens the same choice
  await page.getByRole('link', { name: 'Your tasks' }).click();
  await page.locator('.task').filter({ hasText: 'Furnace filter' }).getByRole('link', { name: 'Edit' }).click();
  await expect(page.getByLabel('Repeats')).toHaveValue('EVERY_N_MONTHS');
  await expect(page.getByLabel('Every how many months?')).toHaveValue('6');
});

test('a task gets a color, shown as a dot on the week and Your tasks, and can lose it (BILLIAMVT-65)', async ({ page }) => {
  await signUpWithHousehold(page, 'Pat');
  await page.getByRole('link', { name: 'Add a task' }).click();
  const taskName = page.getByLabel('Task', { exact: true });
  await formReady(taskName);
  await taskName.fill('Dishes');
  await page.getByLabel('Repeats').selectOption({ label: 'Every day' });
  await expect(page.getByRole('radio', { name: 'None' })).toBeChecked();
  await page.getByRole('radio', { name: 'Teal' }).check();
  await expect(page.locator('.color-name')).toHaveText('Teal');
  await page.getByRole('button', { name: 'Save task' }).click();

  const dot = today(page).locator('.occurrence').filter({ hasText: 'Dishes' }).locator('.task-color-dot');
  await expect(dot).toHaveAttribute('data-color', 'TEAL');
  await page.getByRole('link', { name: 'Your tasks' }).click();
  const row = page.locator('.task').filter({ hasText: 'Dishes' });
  await expect(row.locator('.task-color-dot')).toHaveAttribute('data-color', 'TEAL');

  // Back to no color
  await row.getByRole('link', { name: 'Edit' }).click();
  await expect(page.getByRole('radio', { name: 'Teal' })).toBeChecked();
  await page.getByRole('radio', { name: 'None' }).check();
  await page.getByRole('button', { name: 'Save task' }).click();
  await expect(page.locator('.task').filter({ hasText: 'Dishes' }).locator('.task-color-dot')).toHaveCount(0);
});
