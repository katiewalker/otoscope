import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider } from '@tanstack/react-router'
import './styles.css'
import { isSignedOut } from './api/client'
import { makeRouter } from './router'

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      retry: (count, error) => !isSignedOut(error) && count < 2,
      refetchOnWindowFocus: false,
    },
  },
})
const router = makeRouter(queryClient)

const root = document.getElementById('root')
if (!root) throw new Error('index.html has no #root element')

createRoot(root).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  </StrictMode>,
)
