import { useState } from 'react'

const cookieName = 'api2agent_cookie_preference'
const secondsInYear = 31_536_000

function hasPreference(): boolean {
  return document.cookie.split(';').some(entry => {
    const value = entry.trim()
    return value === cookieName + '=accepted' || value === cookieName + '=rejected'
  })
}

export function CookiePreferences() {
  const [open, setOpen] = useState(() => !hasPreference())

  function choose(value: 'accepted' | 'rejected') {
    const secure = window.location.protocol === 'https:' ? '; Secure' : ''
    document.cookie = `${cookieName}=${value}; Max-Age=${secondsInYear}; Path=/; SameSite=Lax${secure}`
    setOpen(false)
  }

  return <>
    <button type="button" className="home-text-button" onClick={() => setOpen(true)}>Cookie settings</button>
    {open && <section className="cookie-notice" aria-labelledby="cookie-heading">
      <div>
        <h2 id="cookie-heading">Cookie preferences</h2>
        <p>Studio Pro uses a session cookie. This choice is saved on this device.</p>
      </div>
      <div className="cookie-actions">
        <button type="button" className="cookie-reject" onClick={() => choose('rejected')}>Reject optional</button>
        <button type="button" className="pro-button" onClick={() => choose('accepted')}>Accept cookies</button>
      </div>
    </section>}
  </>
}
