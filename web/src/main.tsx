import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { ListScreen } from './ListScreen'
import './styles.css'

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <ListScreen />
  </StrictMode>,
)
