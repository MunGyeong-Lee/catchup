import { readSocialCallback } from './socialRequests.js'
import SessionGate from './SessionGate.jsx'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import './index.css'
import App from './App.jsx'

let pendingCallback = readSocialCallback(window.location, window.history)

function takeSocialCallback() {
  const callback = pendingCallback
  pendingCallback = null
  return callback
}

createRoot(document.getElementById('root')).render(
  <StrictMode>
    <SessionGate takeSocialCallback={takeSocialCallback}><App /></SessionGate>
  </StrictMode>,
)
