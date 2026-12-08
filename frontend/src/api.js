async function request(path, { token, ...options } = {}) {
  const response = await fetch(path, {
    ...options,
    headers: {
      ...(options.body ? { 'Content-Type': 'application/json' } : {}),
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...options.headers,
    },
  })

  const body = await response.json().catch(() => null)
  if (!response.ok) {
    throw new Error(body?.message || body?.detail || `Yêu cầu thất bại (${response.status}).`)
  }
  return body
}

export function login(credentials) {
  return request('/api/identity/auth/login', {
    method: 'POST',
    body: JSON.stringify(credentials),
  })
}

export function getSeats(showtimeId, { signal } = {}) {
  return request(`/api/booking/showtimes/${showtimeId}/seats`, { signal })
}

export function searchTmdbMovies(query, { signal } = {}) {
  return searchTmdbMoviePage(query, 1, { signal }).then((page) => page.results)
}

export function searchTmdbMoviePage(query, page, { signal } = {}) {
  return request(`/api/catalog/tmdb/search?query=${encodeURIComponent(query)}&page=${page}`, { signal })
}

export function getNowPlayingMovies(page, { signal } = {}) {
  return request(`/api/catalog/tmdb/now-playing?page=${page}`, { signal })
}

export function getTmdbMovieDetails(tmdbId, { signal } = {}) {
  return request(`/api/catalog/tmdb/${tmdbId}`, { signal })
}

export function askTmdbMovieAgent(message, {
  signal,
  history = [],
  contextMovieId = null,
  contextPersonId = null,
  contextPersonName = null,
} = {}) {
  return request('/api/catalog/tmdb/agent', {
    method: 'POST',
    body: JSON.stringify({
      message,
      history,
      contextMovieId,
      contextPersonId,
      contextPersonName,
    }),
    signal,
  })
}

export async function getAllNowPlayingMovies({ signal } = {}) {
  const firstPage = await getNowPlayingMovies(1, { signal })
  const remainingPages = await Promise.all(
    Array.from(
      { length: Math.max(firstPage.totalPages - 1, 0) },
      (_, index) => getNowPlayingMovies(index + 2, { signal }),
    ),
  )

  return {
    ...firstPage,
    results: [...firstPage.results, ...remainingPages.flatMap((page) => page.results)],
  }
}

export function getCatalogMovies(status = 'ALL') {
  return request(`/api/catalog/movies?status=${encodeURIComponent(status)}`)
}

export function getShowtimes() {
  return request('/api/catalog/showtimes')
}

export function getCinemas() {
  return request('/api/catalog/cinemas')
}

export function getAuditoriums(cinemaId) {
  return request(`/api/catalog/cinemas/${cinemaId}/auditoriums`)
}

export function holdSeats(token, showtimeId, seats) {
  return request('/api/booking/bookings/holds', {
    token,
    method: 'POST',
    body: JSON.stringify({ showtimeId, seats }),
  })
}

export function cancelBooking(token, reference) {
  return request(`/api/booking/bookings/${encodeURIComponent(reference)}/cancel`, {
    token,
    method: 'POST',
  })
}

export function getBooking(token, reference, { signal } = {}) {
  return request(`/api/booking/bookings/${encodeURIComponent(reference)}`, { token, signal })
}

export function demoPayment(token, reference, idempotencyKey) {
  return request(`/api/booking/bookings/${reference}/demo-payment`, {
    token,
    method: 'POST',
    body: JSON.stringify({ succeeded: true, idempotencyKey }),
  })
}

export function validateTicket(token, ticketCode) {
  return request('/api/booking/staff/tickets/validate', {
    token,
    method: 'POST',
    body: JSON.stringify({ ticketCode }),
  })
}

export function searchStaffBookings(token, query = '') {
  return request(`/api/booking/staff/bookings?query=${encodeURIComponent(query)}`, { token })
}

export function cancelStaffBooking(token, reference) {
  return request(`/api/booking/staff/bookings/${encodeURIComponent(reference)}/cancel`, {
    token,
    method: 'POST',
  })
}

export function changeStaffBooking(token, reference, showtimeId, seats) {
  return request(`/api/booking/staff/bookings/${encodeURIComponent(reference)}/change`, {
    token,
    method: 'POST',
    body: JSON.stringify({ showtimeId, seats }),
  })
}

export function createMovie(token, movie) {
  return request('/api/catalog/admin/movies', {
    token,
    method: 'POST',
    body: JSON.stringify(movie),
  })
}

export function syncTmdbMovie(token, movie) {
  return request('/api/catalog/admin/tmdb-movies', {
    token,
    method: 'POST',
    body: JSON.stringify(movie),
  })
}

export function createShowtime(token, showtime) {
  return request('/api/catalog/admin/showtimes', {
    token,
    method: 'POST',
    body: JSON.stringify(showtime),
  })
}

export function initializeShowtimeSeats(token, showtimeId, cinemaId, priceVnd) {
  return request(`/api/booking/admin/showtimes/${showtimeId}/seats`, {
    token,
    method: 'POST',
    body: JSON.stringify({ cinemaId, priceVnd }),
  })
}

export function listStaff(token) {
  return request('/api/identity/admin/staff', { token })
}

export function createStaff(token, staff) {
  return request('/api/identity/admin/staff', {
    token,
    method: 'POST',
    body: JSON.stringify(staff),
  })
}

export function disableStaff(token, email) {
  return request(`/api/identity/admin/staff/${encodeURIComponent(email)}/disable`, {
    token,
    method: 'PUT',
  })
}
