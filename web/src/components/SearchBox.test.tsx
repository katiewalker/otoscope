import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { SearchBox } from './SearchBox'

describe('SearchBox', () => {
  it('shows the current search text', () => {
    render(<SearchBox value="retry" onChange={vi.fn()} />)

    expect(screen.getByRole('searchbox')).toHaveValue('retry')
  })

  it('reports each typed character to the parent', async () => {
    const onChange = vi.fn()
    render(<SearchBox value="" onChange={onChange} />)

    await userEvent.type(screen.getByRole('searchbox'), 'r')

    expect(onChange).toHaveBeenCalledWith('r')
  })
})
