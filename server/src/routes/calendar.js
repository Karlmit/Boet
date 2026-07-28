import { Router } from 'express';
import { query, tx } from '../db.js';
import { hub } from '../hub.js';
import { HOUSEHOLD_ID } from '../seed.js';
import { calendarSlotRow } from '../serialize.js';

export const calendar = Router();

export const CALENDAR_SELECT = `
  SELECT rc.household_id, rc.weekday, rc.target_date::text AS target_date, rc.updated_at,
         r.id AS recipe_id, r.data AS recipe_data
  FROM recipe_calendar rc
  JOIN recipes r ON r.id = rc.recipe_id
`;

function ymd(date) {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

// The next date (today included) whose weekday matches `weekday` (0=Monday..
// 6=Sunday) — computed from the server's local clock, not UTC, so a slot
// assigned near midnight lands on the calendar day a person would expect.
function nextDateForWeekday(weekday) {
  const now = new Date();
  const todayWeekday = (now.getDay() + 6) % 7; // JS getDay(): 0=Sun..6=Sat -> 0=Mon..6=Sun
  const delta = (weekday - todayWeekday + 7) % 7;
  return ymd(new Date(now.getFullYear(), now.getMonth(), now.getDate() + delta));
}

// This week's (still-active) assignments, one row per occupied weekday.
// Already-passed slots are excluded by the target_date filter — see schema.js.
calendar.get('/calendar', async (req, res) => {
  const { rows } = await query(
    `${CALENDAR_SELECT} WHERE rc.household_id=$1 AND rc.target_date >= CURRENT_DATE ORDER BY rc.weekday`,
    [HOUSEHOLD_ID]
  );
  res.json(rows.map(calendarSlotRow));
});

// Assign a recipe to a weekday (0=Monday..6=Sunday) — replaces whatever
// recipe already occupies that weekday. A recipe occupies at most one
// calendar day at a time, so this also clears any other weekday it was
// previously on (moving it, rather than leaving a stale duplicate).
// body: { weekday: 0-6 } -> calendarSlotRow
calendar.post('/recipes/:id/calendar', async (req, res) => {
  const weekday = Number((req.body || {}).weekday);
  if (!Number.isInteger(weekday) || weekday < 0 || weekday > 6) {
    return res.status(400).json({ error: 'weekday must be an integer 0-6' });
  }
  const targetDate = nextDateForWeekday(weekday);
  const { ok, clearedWeekdays } = await tx(async (c) => {
    const { rows: exists } = await c.query(
      `SELECT id FROM recipes WHERE id=$1 AND household_id=$2`,
      [req.params.id, HOUSEHOLD_ID]
    );
    if (exists.length === 0) return { ok: false, clearedWeekdays: [] };
    const { rows: cleared } = await c.query(
      `DELETE FROM recipe_calendar WHERE household_id=$1 AND recipe_id=$2 AND weekday<>$3 RETURNING weekday`,
      [HOUSEHOLD_ID, req.params.id, weekday]
    );
    await c.query(
      `INSERT INTO recipe_calendar (household_id, weekday, recipe_id, target_date, updated_at)
       VALUES ($1,$2,$3,$4,now())
       ON CONFLICT (household_id, weekday) DO UPDATE SET
         recipe_id=EXCLUDED.recipe_id, target_date=EXCLUDED.target_date, updated_at=now()`,
      [HOUSEHOLD_ID, weekday, req.params.id, targetDate]
    );
    return { ok: true, clearedWeekdays: cleared.map((r) => r.weekday) };
  });
  if (!ok) return res.status(404).json({ error: 'not found' });
  for (const wd of clearedWeekdays) hub.emit('delete', 'calendarSlot', { weekday: wd });
  const { rows } = await query(`${CALENDAR_SELECT} WHERE rc.household_id=$1 AND rc.weekday=$2`, [HOUSEHOLD_ID, weekday]);
  const payload = calendarSlotRow(rows[0]);
  hub.emit('update', 'calendarSlot', payload);
  res.status(201).json(payload);
});

// Unassign this recipe from the calendar, wherever it currently sits (a
// recipe occupies at most one weekday — see the POST handler above).
calendar.delete('/recipes/:id/calendar', async (req, res) => {
  const { rows } = await query(
    `DELETE FROM recipe_calendar WHERE household_id=$1 AND recipe_id=$2 RETURNING weekday`,
    [HOUSEHOLD_ID, req.params.id]
  );
  for (const r of rows) hub.emit('delete', 'calendarSlot', { weekday: r.weekday });
  res.json({ ok: true });
});

// Clear whatever recipe occupies a given weekday — used by the Kalender
// page's per-day remove action, which knows the weekday but not necessarily
// which recipe (or doesn't need to look it up) to clear it.
calendar.delete('/calendar/:weekday', async (req, res) => {
  const weekday = Number(req.params.weekday);
  if (!Number.isInteger(weekday) || weekday < 0 || weekday > 6) {
    return res.status(400).json({ error: 'weekday must be an integer 0-6' });
  }
  const { rows } = await query(
    `DELETE FROM recipe_calendar WHERE household_id=$1 AND weekday=$2 RETURNING weekday`,
    [HOUSEHOLD_ID, weekday]
  );
  if (rows.length === 0) return res.status(404).json({ error: 'not found' });
  hub.emit('delete', 'calendarSlot', { weekday });
  res.json({ ok: true });
});
