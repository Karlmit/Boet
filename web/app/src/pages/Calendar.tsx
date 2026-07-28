import { Link } from 'react-router-dom';
import { useBoetStore } from '../state/store';
import { api } from '../api/client';
import { RestaurantIcon } from '../components/icons';

const WEEKDAY_LABELS = ['Måndag', 'Tisdag', 'Onsdag', 'Torsdag', 'Fredag', 'Lördag', 'Söndag'];

export default function CalendarPage() {
  const { calendarSlots } = useBoetStore();

  async function removeDay(weekday: number) {
    await api.delete(`/api/calendar/${weekday}`);
  }

  return (
    <div className="page-paper" style={{ maxWidth: 720 }}>
      <h1 className="headline" style={{ marginBottom: 16 }}>
        Kalender
      </h1>
      <div className="calendar-week">
        {WEEKDAY_LABELS.map((label, weekday) => {
          const slot = calendarSlots.find((s) => s.weekday === weekday);
          return (
            <div key={label} className="calendar-day-card">
              <span className="calendar-day-name">{label}</span>
              {slot ? (
                <>
                  <Link to={`/recipes/${slot.recipe.id}`} className="calendar-day-recipe">
                    <span className="calendar-day-recipe-image">
                      {slot.recipe.image ? <img src={slot.recipe.image} alt="" /> : <RestaurantIcon size={22} />}
                    </span>
                    <span className="calendar-day-recipe-name">{slot.recipe.name || 'Namnlöst recept'}</span>
                  </Link>
                  <button className="btn-ghost btn-small" onClick={() => removeDay(weekday)}>
                    Ta bort
                  </button>
                </>
              ) : (
                <span className="calendar-day-empty">Inget planerat</span>
              )}
            </div>
          );
        })}
      </div>
    </div>
  );
}
