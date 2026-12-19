import './UserMenu.css'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { viewerQuery } from '../api/queries'

/** The signed-in user's avatar and name, with Sign out. */
export function UserMenu() {
  const viewer = useQuery(viewerQuery).data?.viewer
  const queryClient = useQueryClient()
  const signOut = useMutation({
    mutationFn: () => fetch('/auth/logout', { method: 'POST', credentials: 'same-origin' }),
    onSuccess: () => {
      queryClient.clear()
      window.location.assign('/')
    },
  })
  if (!viewer) return null
  return (
    <div className="user-menu">
      <img src={viewer.avatarUrl} alt="" width={24} height={24} />
      <span>{viewer.name ?? viewer.username}</span>
      <button
        type="button"
        className="link-button"
        onClick={() => {
          signOut.mutate()
        }}
      >
        Sign out
      </button>
    </div>
  )
}
