import { useState } from 'react'
import { ListStatus, Pager } from './ListParts'
import { useList } from './useList'

export default function ClinicList({ onOpen }) {
  const [page, setPage] = useState(0)
  const clinics = useList(`/clinics?page=${page}`)

  return (
    <>
      <h1>Choose a clinic</h1>
      <ListStatus list={clinics} emptyText="There are no clinics to show." />
      <ul className="clinics">
        {clinics.items.map((clinic) => (
          <li key={clinic.id}>
            <button onClick={() => onOpen(clinic)}>
              <strong>{clinic.name}</strong>
              <span>{clinic.address}</span>
              <span>{clinic.country}</span>
            </button>
          </li>
        ))}
      </ul>
      <Pager page={page} hasNext={clinics.hasNext} disabled={clinics.loading} onChange={setPage} />
    </>
  )
}
