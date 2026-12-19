import './SearchBox.css'
export function SearchBox({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  return (
    <label className="search-box">
      <span>Search</span>
      <input
        type="search"
        placeholder="Filter by repo, author, title"
        value={value}
        onChange={(e) => {
          onChange(e.target.value)
        }}
      />
    </label>
  )
}
