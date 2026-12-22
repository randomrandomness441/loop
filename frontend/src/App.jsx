import { useState } from 'react'
import ClinicList from './ClinicList'
import ClinicPage from './ClinicPage'
import { ListStatus } from './ListParts'
import { useList } from './useList'

export default function App() {
  const users = useList('/users?size=100')
  const [userId, setUserId] = useState('')
  const [clinic, setClinic] = useState(null)

  return (
    <>
      <header className="top-bar">
        <strong>Clinic booking</strong>
        <label>
          You are{' '}
          <select value={userId} onChange={(event) => setUserId(event.target.value)}>
            <option value="" disabled>
              Choose a user
            </option>
            {users.items.map((user) => (
              <option key={user.id} value={user.id}>
                {user.name}
              </option>
            ))}
          </select>
        </label>
      </header>

      <main>
        <ListStatus list={users} emptyText="There are no users yet." />
        {users.items.length > 0 && !userId && <p>Choose who you are at the top of the page to start.</p>}
        {userId && !clinic && <ClinicList onOpen={setClinic} />}
        {/* A new key makes React start the page again, so switching user
            also closes the previous user's payment screen. */}
        {userId && clinic && (
          <ClinicPage key={userId} userId={userId} clinic={clinic} onBack={() => setClinic(null)} />
        )}
      </main>
    </>
  )
}
