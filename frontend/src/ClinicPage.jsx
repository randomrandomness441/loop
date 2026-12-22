import { useState } from 'react'
import { api } from './api'
import { ListStatus, Pager } from './ListParts'
import { formatDay, formatTime } from './time'
import { useList } from './useList'

// The slots of one clinic. The user's own slot and its countdown belong to BookingArea.
export default function ClinicPage({
  userId,
  clinic,
  page,
  setPage,
  reload,
  onSlots,
  onHeld,
  onRefused,
  onOpenMine,
  onAction,
  onBack,
}) {
  // The slots refresh every 2 seconds while they are on the screen.
  const slots = useList(`/clinics/${clinic.id}/slots?page=${page}`, userId, {
    onLoaded: onSlots,
    refreshMs: 2000,
    reload,
  })
  const [selectedId, setSelectedId] = useState(null) // the highlighted slot
  // Taken from the newest list, so it is no longer selected once somebody else takes it.
  const selected = slots.items.find((slot) => slot.id === selectedId && slot.status === 'AVAILABLE')
  const [holding, setHolding] = useState(false) // true while the hold request runs
  const [holdError, setHoldError] = useState(null)

  function changePage(newPage) {
    setPage(newPage)
    setSelectedId(null)
    setHoldError(null)
    onAction()
  }

  // Clicking the selected slot again unselects it.
  function selectSlot(slot) {
    setSelectedId(slot.id === selectedId ? null : slot.id)
    setHoldError(null)
    onAction()
  }

  async function hold() {
    setHolding(true)
    setHoldError(null)
    try {
      onHeld(await api(`/slots/${selected.id}/hold`, { method: 'POST', userId }))
    } catch (error) {
      if (error.status === 409) {
        setSelectedId(null)
        onRefused(error.message)
      } else setHoldError(error.message)
    }
    setHolding(false)
  }

  return (
    <>
      <button className="link" onClick={onBack}>
        Back to clinics
      </button>
      <h1>{clinic.name}</h1>
      <p>
        {clinic.address}, {clinic.country}
      </p>
      <p>
        Times are shown in the clinic's time zone: <strong>{clinic.timeZone}</strong>
      </p>

      <ListStatus list={slots} emptyText="There are no upcoming slots to show." />
      {groupByDay(slots.items).map((group) => (
        <section key={group.day}>
          <h2>{group.day}</h2>
          <ul className="slots">
            {group.slots.map((slot) => (
              <li key={slot.id}>
                <SlotButton
                  slot={slot}
                  selected={selected?.id === slot.id}
                  disabled={holding}
                  onClick={() => (slot.mine ? onOpenMine(slot) : selectSlot(slot))}
                />
              </li>
            ))}
          </ul>
        </section>
      ))}
      <Pager page={page} hasNext={slots.hasNext} disabled={slots.loading || holding} onChange={changePage} />

      {selected && (
        <div className="hold-bar">
          <div>
            <strong>
              {formatDay(selected.startsAt, selected.timeZone)}, {formatTime(selected.startsAt, selected.timeZone)}
            </strong>
            <div>{selected.doctor.name}</div>
            {holdError && (
              <div className="error-text" role="alert">
                {holdError}
                <br />
                Please try again.
              </div>
            )}
          </div>
          <button className="primary" disabled={holding} onClick={hold}>
            Hold
          </button>
        </div>
      )}
    </>
  )
}

function SlotButton({ slot, selected, disabled, onClick }) {
  // The user's own HELD or PAYING slot can be opened again. BOOKED is final.
  const canSelect = slot.status === 'AVAILABLE' || (slot.mine && slot.status !== 'BOOKED')

  let className = 'slot'
  if (slot.mine) className += ' mine'
  if (selected) className += ' selected'

  return (
    <button className={className} aria-pressed={selected} disabled={disabled || !canSelect} onClick={onClick}>
      <strong>
        {formatTime(slot.startsAt, slot.timeZone)} - {formatTime(slot.endsAt, slot.timeZone)}
      </strong>
      <span>{slot.doctor.name}</span>
      <span>{slot.doctor.specialty}</span>
      <span className="status">{selected ? 'Selected' : statusText(slot)}</span>
    </button>
  )
}

function statusText(slot) {
  if (slot.status === 'AVAILABLE') return 'Available'
  if (slot.status === 'BOOKED') return 'Booked'
  if (!slot.mine) return 'On hold' // HELD or PAYING by somebody else
  return slot.status === 'PAYING' ? 'Payment in progress' : 'Held for you'
}

// The slots arrive earliest first, so a new day starts whenever the day changes.
function groupByDay(slots) {
  const groups = []
  for (const slot of slots) {
    const day = formatDay(slot.startsAt, slot.timeZone)
    const lastGroup = groups[groups.length - 1]
    if (lastGroup?.day === day) lastGroup.slots.push(slot)
    else groups.push({ day, slots: [slot] })
  }
  return groups
}
