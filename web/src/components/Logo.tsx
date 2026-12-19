import './Logo.css'
/** otoscope's mark, for the top bar and the sign-in page. */
export function Logo() {
  return (
    <span className="logo" aria-hidden="true">
      <svg
        width="16"
        height="16"
        viewBox="0 0 16 16"
        fill="none"
        stroke="#FFFFFF"
        strokeWidth="1.75"
        strokeLinecap="round"
      >
        <path d="M5 3v10M11 3v4a3 3 0 0 1-3 3H5" />
      </svg>
    </span>
  )
}
