import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom'
import CatalogPage from './features/catalog/CatalogPage'
import AuthPage from './features/auth/AuthPage'
import { RedirectIfAuthed, RequireAuth } from './features/auth/RequireAuth'

function App() {
  return (
    <BrowserRouter>
      <Routes>
        <Route path="/login" element={<RedirectIfAuthed><AuthPage mode="login" /></RedirectIfAuthed>} />
        <Route path="/forgot-password" element={<RedirectIfAuthed><AuthPage mode="forgot" /></RedirectIfAuthed>} />
        <Route path="/catalog/:kind" element={<RequireAuth><CatalogPage /></RequireAuth>} />
        <Route path="*" element={<Navigate to="/catalog/products" replace />} />
      </Routes>
    </BrowserRouter>
  )
}

export default App
