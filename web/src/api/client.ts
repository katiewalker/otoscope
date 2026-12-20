import createClient from 'openapi-fetch'
import type { components, paths } from './schema'

export type ChangeListSummary = components['schemas']['ChangeListSummary']
export type ChangeListRef = components['schemas']['ChangeListRef']
export type Person = components['schemas']['Person']
export type Activity = components['schemas']['Activity']
export type Side = components['schemas']['Side']
export type FileDiff = components['schemas']['FileDiff']
export type Thread = components['schemas']['Thread']
export type Comment = Thread['comments'][number]
export type GetChangeListResponse = components['schemas']['GetChangeListResponse']

/** Typed functions for each API call, e.g. `unwrap(api.GET('/GetViewer'))`. */
export const api = createClient<paths>({ baseUrl: '/api', credentials: 'same-origin' })

/** A failed API call. status 401 means the user needs to sign in. */
export class ApiError extends Error {
  constructor(
    public status: number,
    message: string,
  ) {
    super(message)
  }
}

/** Unwraps an openapi-fetch result, throwing ApiError on failure. */
export async function unwrap<T>(
  p: Promise<{ data?: T; error?: unknown; response: Response }>,
): Promise<T> {
  const { data, error, response } = await p
  if (data === undefined) {
    const message = (error as { message?: string } | undefined)?.message ?? response.statusText
    throw new ApiError(response.status, message)
  }
  return data
}

export const isSignedOut = (e: unknown) => e instanceof ApiError && e.status === 401
