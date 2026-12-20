import './RangePresets.css'

export type Preset = 'WHOLE_PR' | 'SINCE_LAST_REVIEW'

/**
 * The Whole PR and Since last review buttons. [selected] is the preset the shown range matches, if
 * any; Since last review is off when the user has no review to count from.
 */
export function RangePresets({
  selected,
  canShowSinceLastReview,
  onPick,
}: {
  selected: Preset | null
  canShowSinceLastReview: boolean
  onPick: (preset: Preset) => void
}) {
  return (
    <div className="range-presets" role="group" aria-label="View">
      <button
        type="button"
        aria-pressed={selected === 'WHOLE_PR'}
        onClick={() => {
          onPick('WHOLE_PR')
        }}
      >
        Whole PR
      </button>
      <button
        type="button"
        aria-pressed={selected === 'SINCE_LAST_REVIEW'}
        disabled={!canShowSinceLastReview}
        onClick={() => {
          onPick('SINCE_LAST_REVIEW')
        }}
      >
        Since last review
      </button>
    </div>
  )
}
