import { useEffect, useMemo, useState } from 'react'
import QRCode from 'qrcode'
import { askTmdbMovieAgent, cancelBooking as cancelBookingRequest, createShowtime as createShowtimeRequest, createStaff as createStaffRequest, demoPayment, disableStaff as disableStaffRequest, getAllNowPlayingMovies, getAuditoriums, getBooking, getCatalogMovies, getCinemas, getNowPlayingMovies, getSeats, getShowtimes, getTmdbMovieDetails, holdSeats, initializeShowtimeSeats, listStaff, login, searchTmdbMoviePage, searchTmdbMovies, syncTmdbMovie as syncTmdbMovieRequest, validateTicket as validateTicketRequest } from './api'
import './App.css'

const seatRows = ['A', 'B', 'C', 'D', 'E', 'F']
const LOGIN_EMAILS = {
  customer: 'customer@cinema.demo',
  staff: 'checker@cinema.demo',
  admin: 'admin@cinema.demo',
}
const tmdbGenres = {
  12: 'Phiêu lưu',
  14: 'Giả tưởng',
  16: 'Hoạt hình',
  18: 'Chính kịch',
  27: 'Kinh dị',
  28: 'Hành động',
  35: 'Hài',
  36: 'Lịch sử',
  37: 'Viễn Tây',
  53: 'Giật gân',
  80: 'Tội phạm',
  99: 'Tài liệu',
  878: 'Khoa học viễn tưởng',
  9648: 'Bí ẩn',
  10402: 'Âm nhạc',
  10749: 'Lãng mạn',
  10751: 'Gia đình',
  10752: 'Chiến tranh',
  10770: 'Phim truyền hình',
}

function makeMovieSlug(movie) {
  const source = String(movie?.title || movie?.originalTitle || movie?.original || 'phim')
  return source
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/đ/g, 'd')
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-|-$/g, '')
}

function formatShowtimeDate(value) {
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? String(value || '')
    : date.toLocaleString('vi-VN', { dateStyle: 'short', timeStyle: 'short' })
}

function formatShowtimeTime(value) {
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? ''
    : date.toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' })
}

function isBookingIntent(message) {
  return /(?:đặt|mua)\s+vé|book\s+(?:a\s+)?ticket/i.test(message)
}

function mapTmdbMovie(movie, index, nowPlaying = false) {
  return {
    ...movie,
    original: movie.originalTitle || movie.title,
    genre: movie.genreIds.map((id) => tmdbGenres[id]).filter(Boolean).join(', '),
    rating: 'TMDB',
    badge: nowPlaying ? 'ĐANG CHIẾU' : 'TMDB',
    gradient: 'poster-new',
    art: String(index + 1).padStart(2, '0'),
    times: [],
    showtimeIds: [],
    source: 'tmdb',
  }
}

function mapCatalogMovie(movie) {
  return {
    id: movie.id,
    tmdbId: movie.tmdb_id ?? movie.tmdbId ?? null,
    title: movie.title,
    original: movie.original_title || movie.originalTitle || movie.title,
    originalTitle: movie.original_title || movie.originalTitle || movie.title,
    genre: movie.genre || '',
    duration: movie.runtime_minutes || movie.runtimeMinutes || 0,
    rating: movie.age_rating || movie.ageRating || '—',
    badge: movie.status === 'NOW_SHOWING' ? 'ĐANG CHIẾU' : 'SẮP CHIẾU',
    overview: movie.synopsis || '',
    posterUrl: movie.poster_url || movie.posterUrl || '',
    gradient: 'poster-new',
    art: String(movie.id).padStart(2, '0'),
    times: [],
    showtimeIds: [],
    source: 'catalog',
  }
}

function mapCatalogMovies(catalogMovies, showtimes) {
  const schedulesByMovie = new Map()
  showtimes.forEach((showtime) => {
    const movieId = Number(showtime.movie_id ?? showtime.movieId)
    const schedules = schedulesByMovie.get(movieId) || []
    const startsAt = showtime.starts_at ?? showtime.startsAt
    const time = startsAt ? formatShowtimeTime(startsAt) : ''
    if (time) schedules.push({ id: showtime.id, time })
    schedulesByMovie.set(movieId, schedules)
  })

  return catalogMovies.map((movie) => {
    const schedules = schedulesByMovie.get(Number(movie.id)) || []
    return {
      ...mapCatalogMovie(movie),
      times: schedules.map((schedule) => schedule.time),
      showtimeIds: schedules.map((schedule) => schedule.id),
    }
  })
}

function attachTmdbShowtimes(movie, showtimes) {
  const schedules = showtimes
    .filter((showtime) => Number(showtime.tmdb_id) === Number(movie.id))
    .map((showtime) => ({
      id: showtime.id,
      time: formatShowtimeTime(showtime.starts_at),
    }))

  return {
    ...movie,
    times: schedules.map((schedule) => schedule.time),
    showtimeIds: schedules.map((schedule) => schedule.id),
  }
}

function Icon({ name, className = '' }) {
  return <i className={`bi bi-${name} ${className}`} aria-hidden="true" />
}

function App() {
  const initialPath = decodeURIComponent(window.location.pathname).replace(/^\/+|\/+$/g, '')
  const initialProtectedRole = initialPath === 'admin' || initialPath === 'staff' ? initialPath : null
  const [movies, setMovies] = useState([])
  const [showtimeRecords, setShowtimeRecords] = useState([])
  const [cinemas, setCinemas] = useState([])
  const [nowPlayingMovies, setNowPlayingMovies] = useState([])
  const [tmdbMovies, setTmdbMovies] = useState([])
  const [tmdbLoading, setTmdbLoading] = useState(false)
  const [tmdbError, setTmdbError] = useState('')
  const [moviePage, setMoviePage] = useState(1)
  const [moviePageInfo, setMoviePageInfo] = useState({ page: 1, totalPages: 1, totalResults: 0 })
  const [view, setView] = useState(initialProtectedRole ? 'restricted' : initialPath ? 'movie-detail' : 'home')
  const [search, setSearch] = useState('')
  const [cinema, setCinema] = useState('CGV Vincom Center')
  const [bookingReturnView, setBookingReturnView] = useState('home')
  const [selectedMovie, setSelectedMovie] = useState(null)
  const [selectedTime, setSelectedTime] = useState('')
  const [selectedSeats, setSelectedSeats] = useState([])
  const [bookingStep, setBookingStep] = useState('seats')
  const [holdSeconds, setHoldSeconds] = useState(300)
  const [booking, setBooking] = useState(null)
  const [adminTab, setAdminTab] = useState('overview')
  const [staffTab, setStaffTab] = useState('overview')
  const [ticketInput, setTicketInput] = useState('')
  const [ticketMessage, setTicketMessage] = useState(null)
  const [usedTickets, setUsedTickets] = useState([])
  const [staffMembers, setStaffMembers] = useState(null)
  const [showStaffForm, setShowStaffForm] = useState(false)
  const [staffForm, setStaffForm] = useState({ fullName: '', email: '', password: '', roleCode: 'STAFF_CASHIER', cinemaId: '1' })
  const [accessToken, setAccessToken] = useState('')
  const [authUser, setAuthUser] = useState(null)
  const [loginOpen, setLoginOpen] = useState(Boolean(initialProtectedRole))
  const [loginRole, setLoginRole] = useState(initialProtectedRole || 'customer')
  const [loginForm, setLoginForm] = useState({ email: LOGIN_EMAILS[initialProtectedRole || 'customer'], password: '' })
  const [loginError, setLoginError] = useState('')
  const [apiError, setApiError] = useState('')
  const [busy, setBusy] = useState(false)
  const [seatInventory, setSeatInventory] = useState(null)
  const [bookingHold, setBookingHold] = useState(null)
  const [selectedMovieDetail, setSelectedMovieDetail] = useState(null)
  const [movieDetailLoading, setMovieDetailLoading] = useState(false)
  const [movieDetailError, setMovieDetailError] = useState('')
  const [agentOpen, setAgentOpen] = useState(false)
  const [agentInput, setAgentInput] = useState('')
  const [agentLoading, setAgentLoading] = useState(false)
  const [agentDetails, setAgentDetails] = useState(null)
  const [agentConversationMovie, setAgentConversationMovie] = useState(null)
  const [agentConversationPerson, setAgentConversationPerson] = useState(null)
  const [agentBooking, setAgentBooking] = useState(null)
  const [agentMessages, setAgentMessages] = useState([
    { role: 'assistant', text: 'Xin chào! Mình là trợ lý điện ảnh Cinema Club. Bạn có thể hỏi về bất kỳ bộ phim nào — nội dung, diễn viên, đạo diễn, hoặc đơn giản trò chuyện với mình.' },
  ])

  const filteredMovies = useMemo(
    () => (search.trim().length >= 2 ? tmdbMovies : nowPlayingMovies)
      .map((movie) => attachTmdbShowtimes(movie, showtimeRecords)),
    [nowPlayingMovies, search, showtimeRecords, tmdbMovies],
  )
  const bookingShowtimes = selectedMovie?.showtimeIds
    ?.map((showtimeId) => showtimeRecords.find((showtime) => Number(showtime.id) === Number(showtimeId)))
    .filter(Boolean) || []
  const canAccessAdmin = Boolean(accessToken && authUser?.roles.includes('ADMIN'))
  const canAccessStaff = Boolean(accessToken && (
    authUser?.roles.includes('ADMIN') || authUser?.roles.some((role) => role.startsWith('STAFF_'))
  ))
  const protectedView = view === 'admin' || view === 'staff' || view === 'restricted'

  useEffect(() => {
    const query = search.trim()

    const controller = new AbortController()
    const timer = window.setTimeout(() => {
      setTmdbLoading(true)
      setTmdbError('')
      const requestPage = query.length >= 2
        ? searchTmdbMoviePage(query, moviePage, { signal: controller.signal })
        : getNowPlayingMovies(moviePage, { signal: controller.signal })
      requestPage
        .then((result) => {
          const mapMovie = (movie, index) => mapTmdbMovie(movie, index, query.length < 2)
          if (query.length >= 2) setTmdbMovies(result.results.map(mapMovie))
          else setNowPlayingMovies(result.results.map(mapMovie))
          setMoviePageInfo({
            page: result.page,
            totalPages: result.totalPages,
            totalResults: result.totalResults,
          })
        })
        .catch((error) => {
          if (error.name !== 'AbortError') setTmdbError(error.message)
        })
        .finally(() => {
          if (!controller.signal.aborted) setTmdbLoading(false)
        })
    }, 350)

    return () => {
      window.clearTimeout(timer)
      controller.abort()
    }
  }, [moviePage, search])

  useEffect(() => {
    let active = true
    Promise.all([getCatalogMovies('ALL'), getShowtimes(), getCinemas()])
      .then(([catalogMovies, showtimes, activeCinemas]) => {
        if (!active) return
        setShowtimeRecords(showtimes)
        setCinemas(activeCinemas)
        if (activeCinemas.length > 0) setCinema(activeCinemas[0].name)
        setMovies(mapCatalogMovies(catalogMovies, showtimes))
      })
      .catch((error) => {
        if (active) setApiError(error.message)
      })
    return () => { active = false }
  }, [])

  useEffect(() => {
    if (view !== 'booking' || !selectedMovie?.showtimeId) return undefined
    const controller = new AbortController()
    getSeats(selectedMovie.showtimeId, { signal: controller.signal })
      .then((inventory) => {
        if (!controller.signal.aborted) setSeatInventory(inventory)
      })
      .catch((error) => {
        if (!controller.signal.aborted) {
          setSeatInventory([])
          setApiError(error.message)
        }
      })
    return () => controller.abort()
  }, [selectedMovie?.showtimeId, view])

  useEffect(() => {
    if (view !== 'booking' || bookingStep !== 'seats' || selectedSeats.length === 0) return undefined
    const timer = window.setInterval(() => setHoldSeconds((seconds) => Math.max(0, seconds - 1)), 1000)
    return () => window.clearInterval(timer)
  }, [view, bookingStep, selectedSeats.length])

  useEffect(() => {
    if (view !== 'admin' || adminTab !== 'staff' || !accessToken) return undefined
    let active = true
    listStaff(accessToken)
      .then((result) => { if (active) setStaffMembers(result) })
      .catch((error) => {
        if (!active) return
        setStaffMembers([])
        setApiError(error.message)
      })
    return () => { active = false }
  }, [view, adminTab, accessToken])

  useEffect(() => {
    const syncRoute = async () => {
      await Promise.resolve()
      const path = decodeURIComponent(window.location.pathname).replace(/^\/+|\/+$/g, '')
      if (path === 'admin' || path === 'staff') {
        const roles = authUser?.roles || []
        const authorized = path === 'admin'
          ? Boolean(accessToken && roles.includes('ADMIN'))
          : Boolean(accessToken && (roles.includes('ADMIN') || roles.some((role) => role.startsWith('STAFF_'))))
        setSelectedMovieDetail(null)
        if (authorized) {
          setLoginOpen(false)
          setView(path)
        } else {
          setView('restricted')
          setLoginRole(path)
          setLoginForm({ email: LOGIN_EMAILS[path], password: '' })
          setLoginError('')
          setLoginOpen(true)
        }
        return
      }

      if (!path) {
        setView('home')
        setSelectedMovieDetail(null)
        return
      }

      let storedMovie = null
      try {
        const savedMovies = JSON.parse(sessionStorage.getItem('cinema-club-movie-details') || '[]')
        storedMovie = savedMovies.find((movie) => makeMovieSlug(movie) === path)
      } catch {
        storedMovie = null
      }

      if (storedMovie) {
        setSelectedMovieDetail(storedMovie)
        setView('movie-detail')
        setMovieDetailError('')
        return
      }

      setMovieDetailLoading(true)
      setMovieDetailError('')
      setView('movie-detail')
      try {
        const [results, schedules] = await Promise.all([
          searchTmdbMovies(path.replace(/-/g, ' ')),
          getShowtimes(),
        ])
        const mapped = results.map((movie, index) => mapTmdbMovie(movie, index))
        const exact = mapped.find((movie) => makeMovieSlug(movie) === path)
        const movie = exact || mapped[0]
        if (!movie) throw new Error('Không tìm thấy thông tin phim.')
        setSelectedMovieDetail(attachTmdbShowtimes(movie, schedules))
      } catch (error) {
        setSelectedMovieDetail(null)
        setMovieDetailError(error.message)
      } finally {
        setMovieDetailLoading(false)
      }
    }

    syncRoute()
    window.addEventListener('popstate', syncRoute)
    return () => window.removeEventListener('popstate', syncRoute)
  }, [accessToken, authUser])

  useEffect(() => {
    if (!agentOpen) return undefined
    const firstMovie = nowPlayingMovies[0]
    if (!firstMovie?.id) return undefined
    const controller = new AbortController()
    setAgentLoading(true)
    getTmdbMovieDetails(firstMovie.id, { signal: controller.signal })
      .then((details) => {
        if (!controller.signal.aborted) setAgentDetails(details)
      })
      .catch((error) => {
        if (!controller.signal.aborted) setAgentDetails(null)
      })
      .finally(() => {
        if (!controller.signal.aborted) setAgentLoading(false)
      })
    return () => controller.abort()
  }, [agentOpen, nowPlayingMovies])

  useEffect(() => {
    if (!agentOpen) return undefined
    const handleEscape = (event) => {
      if (event.key === 'Escape') setAgentOpen(false)
    }
    window.addEventListener('keydown', handleEscape)
    return () => window.removeEventListener('keydown', handleEscape)
  }, [agentOpen])

  const openBooking = (movie, time, showtimeId) => {
    const showtime = showtimeRecords.find((item) => Number(item.id) === Number(showtimeId))
    setBookingReturnView(view)
    setSelectedMovie({
      ...movie,
      showtimeId,
      auditoriumName: showtime?.auditorium_name || 'Phòng chiếu',
      scheduledAt: showtime?.starts_at,
    })
    setSelectedTime(time)
    setSelectedSeats([])
    setBooking(null)
    setBookingHold(null)
    setSeatInventory(null)
    setApiError(showtimeId ? '' : 'Suất chiếu chưa có dữ liệu ghế từ booking-service.')
    setBookingStep('seats')
    setHoldSeconds(300)
    setView('booking')
    if (!showtimeId) setSeatInventory([])
  }

  const changeBookingShowtime = (event) => {
    const showtime = bookingShowtimes.find((item) => String(item.id) === event.target.value)
    if (!showtime) {
      setApiError('Không tìm thấy suất chiếu đã chọn.')
      return
    }

    setSelectedMovie((current) => current && ({
      ...current,
      showtimeId: showtime.id,
      auditoriumName: showtime.auditorium_name || 'Phòng chiếu',
      scheduledAt: showtime.starts_at,
    }))
    setSelectedTime(formatShowtimeTime(showtime.starts_at))
    setSelectedSeats([])
    setBookingHold(null)
    setSeatInventory(null)
    setApiError('')
    setHoldSeconds(300)
  }

  const goHome = () => {
    window.history.pushState({ view: 'home' }, '', '/')
    setView('home')
    setSelectedMovieDetail(null)
    setMovieDetailError('')
    setSelectedSeats([])
    setBookingStep('seats')
  }

  const goToStaff = () => {
    window.history.pushState({ view: 'staff' }, '', '/staff')
    setView('staff')
  }

  const openMovieDetail = (movie) => {
    const slug = makeMovieSlug(movie)
    try {
      const savedMovies = JSON.parse(sessionStorage.getItem('cinema-club-movie-details') || '[]')
      const nextMovies = [movie, ...savedMovies.filter((item) => makeMovieSlug(item) !== slug)].slice(0, 30)
      sessionStorage.setItem('cinema-club-movie-details', JSON.stringify(nextMovies))
    } catch {
      sessionStorage.setItem('cinema-club-movie-details', JSON.stringify([movie]))
    }
    window.history.pushState({ view: 'movie-detail', slug }, '', `/${slug}`)
    setSelectedMovieDetail(movie)
    setMovieDetailError('')
    setView('movie-detail')
    window.scrollTo({ top: 0, behavior: 'smooth' })
  }

  const addAgentTurn = (userText, assistantText) => {
    setAgentMessages((current) => [
      ...current,
      ...(userText ? [{ role: 'user', text: userText }] : []),
      { role: 'assistant', text: assistantText },
    ])
  }

  const startAgentBooking = async () => {
    setAgentBooking({ step: 'loading-movies' })
    try {
      const [nowPlaying, schedules] = await Promise.all([
        getAllNowPlayingMovies(),
        getShowtimes(),
      ])
      const currentTime = Date.now()
      const availableMovies = nowPlaying
        .map((movie, index) => attachTmdbShowtimes(mapTmdbMovie(movie, index, true), schedules))
        .map((movie) => ({
          ...movie,
          availableShowtimes: schedules.filter((showtime) =>
            Number(showtime.tmdb_id) === Number(movie.id)
            && new Date(showtime.starts_at).getTime() > currentTime
            && new Date(showtime.ends_at).getTime() > currentTime),
        }))
        .filter((movie) => movie.availableShowtimes.length > 0)
      setShowtimeRecords(schedules)
      if (availableMovies.length === 0) {
        setAgentBooking(null)
        addAgentTurn(
          '',
          'Hiện chưa có phim đang chiếu nào có suất chiếu sắp tới được mở bán. Bạn có thể quay lại sau khi rạp cập nhật lịch chiếu.',
        )
        return
      }

      setAgentBooking({ step: 'movies', movies: availableMovies })
      addAgentTurn('', 'Được nhé! Chọn phim đang chiếu mà bạn muốn đặt vé:')
    } catch (error) {
      setAgentBooking(null)
      addAgentTurn('', `Mình chưa tải được danh sách phim và suất chiếu: ${error.message}`)
    }
  }

  const selectAgentBookingMovie = (movie) => {
    setAgentBooking({
      step: 'showtimes',
      movie,
      showtimes: movie.availableShowtimes,
    })
    addAgentTurn(movie.title, `Chọn suất chiếu cho phim ${movie.title}:`)
  }

  const selectAgentBookingShowtime = async (showtime) => {
    const movie = agentBooking?.movie
    if (!movie) return
    addAgentTurn(
      `${showtime.cinema_name} · ${formatShowtimeDate(showtime.starts_at)}`,
      'Đang tải sơ đồ ghế...',
    )
    setAgentBooking({ step: 'loading-seats', movie, showtime })
    try {
      const inventory = await getSeats(showtime.id)
      const availableSeats = inventory.filter((seat) => seat.status === 'AVAILABLE')
      if (availableSeats.length === 0) {
        setAgentBooking({ step: 'showtimes', movie, showtimes: movie.availableShowtimes, error: 'Suất chiếu này hiện không còn ghế trống.' })
        return
      }
      setAgentBooking({
        step: 'seats',
        movie,
        showtime,
        seats: inventory,
        selectedSeats: [],
      })
      addAgentTurn('', 'Chọn một hoặc nhiều ghế còn trống (tối đa 8 ghế):')
    } catch (error) {
      setAgentBooking({
        step: 'showtimes',
        movie,
        showtimes: movie.availableShowtimes,
        error: `Mình chưa tải được sơ đồ ghế: ${error.message}`,
      })
    }
  }

  const toggleAgentBookingSeat = (seatLabel) => {
    setAgentBooking((current) => {
      if (!current || current.step !== 'seats') return current
      const selectedSeats = current.selectedSeats.includes(seatLabel)
        ? current.selectedSeats.filter((seat) => seat !== seatLabel)
        : current.selectedSeats.length < 8
          ? [...current.selectedSeats, seatLabel]
          : current.selectedSeats
      return { ...current, selectedSeats, error: '' }
    })
  }

  const holdAgentBookingSeats = async () => {
    if (!agentBooking || agentBooking.step !== 'seats' || agentBooking.selectedSeats.length === 0) return
    if (!accessToken || !authUser?.roles.includes('CUSTOMER')) {
      addAgentTurn('', 'Đăng nhập bằng tài khoản khách hàng để giữ ghế và đặt vé. Chọn tài khoản khách hàng demo hoặc đăng nhập tài khoản của bạn.')
      openLogin('customer')
      return
    }

    setAgentBooking({ ...agentBooking, step: 'holding', error: '' })
    try {
      const hold = await holdSeats(accessToken, agentBooking.showtime.id, agentBooking.selectedSeats)
      const qrCode = await QRCode.toDataURL(
        `CINEMA-CLUB-DEMO|${hold.reference}|${hold.totalVnd}`,
        { errorCorrectionLevel: 'M', margin: 1, width: 192 },
      )
      setAgentBooking({ ...agentBooking, step: 'payment', hold, qrCode, error: '' })
      addAgentTurn(
        '',
        `Đã giữ ghế ${hold.seats.join(', ')} trong 5 phút. Đây là QR thanh toán demo — không trừ tiền thật. Sau khi xác nhận mô phỏng, mình sẽ kiểm tra trạng thái đơn với backend.`,
      )
    } catch (error) {
      setAgentBooking({ ...agentBooking, step: 'seats', error: error.message })
    }
  }

  const cancelAgentBookingHold = async () => {
    if (!agentBooking?.hold || !accessToken) return
    setAgentBooking({ ...agentBooking, step: 'cancelling', error: '' })
    try {
      await cancelBookingRequest(accessToken, agentBooking.hold.reference)
      setAgentBooking(null)
      addAgentTurn('', 'Đã hủy đơn và trả ghế về trạng thái trống. Bạn có thể bắt đầu đặt vé khác bất cứ lúc nào.')
    } catch (error) {
      setAgentBooking({ ...agentBooking, step: 'payment', error: error.message })
    }
  }

  const confirmAgentDemoPayment = async () => {
    if (!agentBooking?.hold || !accessToken) return
    setAgentBooking({ ...agentBooking, step: 'checking-payment', error: '' })
    try {
      await demoPayment(accessToken, agentBooking.hold.reference, crypto.randomUUID())
      let receipt = null
      for (let attempt = 0; attempt < 6; attempt += 1) {
        receipt = await getBooking(accessToken, agentBooking.hold.reference)
        if (receipt.status === 'CONFIRMED' && receipt.ticketCodes?.length) break
        await new Promise((resolve) => window.setTimeout(resolve, 750))
      }
      if (receipt?.status !== 'CONFIRMED' || !receipt.ticketCodes?.length) {
        throw new Error('Backend chưa xác nhận thanh toán. Đơn vẫn đang được giữ; hãy kiểm tra lại sau.')
      }
      const ticketQrs = await Promise.all(receipt.ticketCodes.map(async (ticketCode) => ({
        ticketCode,
        qrCode: await QRCode.toDataURL(ticketCode, {
          errorCorrectionLevel: 'M',
          margin: 1,
          width: 160,
        }),
      })))
      const confirmedBooking = {
        ...receipt,
        movie: agentBooking.movie.title,
        time: formatShowtimeDate(agentBooking.showtime.starts_at),
        ticketCodes: receipt.ticketCodes,
        code: receipt.ticketCodes[0],
        seats: receipt.seats,
      }
      setBooking(confirmedBooking)
      setAgentBooking({
        ...agentBooking,
        step: 'tickets',
        receipt: confirmedBooking,
        ticketQrs,
        error: '',
      })
      addAgentTurn('', `Thanh toán demo đã được backend xác nhận. Vé của bạn đã phát hành cho ghế ${receipt.seats.join(', ')}.`)
    } catch (error) {
      setAgentBooking({ ...agentBooking, step: 'payment', error: error.message })
    }
  }

  const sendAgentMessage = async (event) => {
    event?.preventDefault()
    const question = agentInput.trim()
    if (!question || agentLoading) return

    setAgentMessages((current) => [...current, { role: 'user', text: question }])
    setAgentInput('')
    setAgentLoading(true)

    if (isBookingIntent(question)) {
      await startAgentBooking()
      setAgentLoading(false)
      return
    }

    try {
      const history = agentMessages
        .slice(-8)
        .map(({ role, text }) => ({ role, text }))
      const result = await askTmdbMovieAgent(question, {
        history,
        contextMovieId: agentConversationMovie?.id ?? agentDetails?.id ?? null,
        contextPersonId: agentConversationPerson?.id ?? null,
        contextPersonName: agentConversationPerson?.name ?? null,
      })
      if (result.tmdbId) setAgentDetails({
        id: result.tmdbId,
        title: result.movieTitle,
      })
      if (result.tmdbId) {
        setAgentConversationMovie({ id: result.tmdbId, title: result.movieTitle })
        if (!result.personId && agentConversationMovie?.id !== result.tmdbId) {
          setAgentConversationPerson(null)
        }
      }
      if (result.personId) {
        setAgentConversationPerson({ id: result.personId, name: result.personName })
      }
      setAgentMessages((current) => [...current, {
        role: 'assistant',
        text: result.answer,
        model: result.model,
      }])
    } catch (error) {
      setAgentMessages((current) => [...current, {
        role: 'assistant',
        text: `Mình chưa lấy được dữ liệu: ${error.message}`,
      }])
    } finally {
      setAgentLoading(false)
    }
  }

  const toggleSeat = (seat) => {
    setSelectedSeats((current) => current.includes(seat) ? current.filter((item) => item !== seat) : [...current, seat])
  }

  const continueToPayment = async () => {
    setApiError('')
    if (accessToken && selectedMovie.showtimeId) {
      setBusy(true)
      try {
        const hold = await holdSeats(accessToken, selectedMovie.showtimeId, selectedSeats)
        setBookingHold({ ...hold, idempotencyKey: crypto.randomUUID() })
      } catch (error) {
        setApiError(error.message)
        setBusy(false)
        return
      }
      setBusy(false)
    } else {
      setApiError('Đang dùng chế độ demo giao diện; cần bật backend và đăng nhập để lưu giữ ghế thật.')
    }
    setBookingStep('payment')
  }

  const cancelBooking = async () => {
    setApiError('')
    if (bookingHold && accessToken) {
      setBusy(true)
      try {
        await cancelBookingRequest(accessToken, bookingHold.reference)
      } catch (error) {
        setApiError(error.message)
        return
      } finally {
        setBusy(false)
      }
    }

    setView(bookingReturnView)
    setSelectedMovie(null)
    setSelectedTime('')
    setSelectedSeats([])
    setSeatInventory(null)
    setBookingHold(null)
    setBooking(null)
    setBookingStep('seats')
    setHoldSeconds(300)
  }

  const completePayment = async () => {
    setApiError('')
    setBusy(true)
    if (accessToken && bookingHold) {
      try {
        const receipt = await demoPayment(accessToken, bookingHold.reference, bookingHold.idempotencyKey)
        const firstCode = receipt.ticketCodes?.[0]
        setBooking({
          reference: receipt.reference,
          code: firstCode || 'Đang chờ cấp vé',
          ticketCodes: receipt.ticketCodes || [],
          seats: receipt.seats || selectedSeats,
          movie: selectedMovie.title,
          time: selectedTime,
        })
        setBookingStep('success')
      } catch (error) {
        setApiError(error.message)
      } finally {
        setBusy(false)
      }
      return
    }
    const reference = `CN${Math.floor(100000 + Math.random() * 900000)}`
    setBooking({ reference, code: `CINE-${Math.floor(100000 + Math.random() * 900000)}`, seats: [...selectedSeats], movie: selectedMovie.title, time: selectedTime })
    setBookingStep('success')
    setBusy(false)
  }

  const openLogin = (role = 'customer') => {
    setLoginRole(role)
    setLoginForm({ email: LOGIN_EMAILS[role], password: '' })
    setLoginError('')
    setLoginOpen(true)
  }

  const submitLogin = async (event) => {
    event.preventDefault()
    setLoginError('')
    setBusy(true)
    try {
      const result = await login(loginForm)
      const roles = result.user.roles
      const authorized = loginRole === 'admin'
        ? roles.includes('ADMIN')
        : loginRole === 'staff'
          ? roles.includes('ADMIN') || roles.some((role) => role.startsWith('STAFF_'))
          : roles.includes('CUSTOMER')
      if (!authorized) {
        setLoginError('Tài khoản không có quyền truy cập khu vực này.')
        return
      }

      setAccessToken(result.accessToken)
      setAuthUser(result.user)
      setLoginOpen(false)
      const nextView = loginRole === 'customer' ? 'home' : loginRole
      const nextPath = nextView === 'home' ? '/' : `/${nextView}`
      window.history.replaceState({ view: nextView }, '', nextPath)
      setView(nextView)
    } catch (error) {
      setLoginError(error.message)
    } finally {
      setBusy(false)
    }
  }

  const continueAsDemo = () => {
    if (loginRole !== 'customer') return
    setLoginOpen(false)
    setAccessToken('')
    setAuthUser(null)
    window.history.replaceState({ view: 'home' }, '', '/')
    setView('home')
  }

  const validateTicket = async (event) => {
    event.preventDefault()
    const code = ticketInput.trim().toUpperCase()
    if (!code) {
      setTicketMessage({ type: 'error', text: 'Vui lòng nhập mã vé để kiểm tra.' })
    } else if (accessToken) {
      try {
        const result = await validateTicketRequest(accessToken, code)
        setTicketMessage({ type: 'success', text: `Vé hợp lệ: ${result.seat}. Đã ghi nhận khách vào rạp.` })
      } catch (error) {
        const alreadyUsed = error.message.toLowerCase().includes('đã được sử dụng')
        setTicketMessage({ type: alreadyUsed ? 'warning' : 'error', text: error.message })
      }
    } else if (usedTickets.includes(code)) {
      setTicketMessage({ type: 'warning', text: 'Vé này đã được sử dụng trước đó.' })
    } else if (booking?.code === code) {
      setUsedTickets((current) => [...current, code])
      setTicketMessage({ type: 'success', text: 'Vé hợp lệ. Đã ghi nhận khách vào rạp.' })
    } else {
      setTicketMessage({ type: 'error', text: 'Đăng nhập để kiểm tra vé trên hệ thống.' })
    }
  }

  const createShowtime = async (showtime) => {
    if (!accessToken) throw new Error('Đăng nhập bằng tài khoản quản trị để tạo suất chiếu.')
    const { tmdbMovie, ...schedule } = showtime
    const catalogMovie = await syncTmdbMovieRequest(accessToken, {
      tmdbId: tmdbMovie.id,
      title: tmdbMovie.title,
      originalTitle: tmdbMovie.originalTitle || tmdbMovie.title,
      synopsis: tmdbMovie.overview || '',
      genre: tmdbMovie.genre || '',
      posterUrl: tmdbMovie.posterUrl || null,
    })
    const createdShowtime = await createShowtimeRequest(accessToken, {
      ...schedule,
      movieId: catalogMovie.id,
    })
    try {
      await initializeShowtimeSeats(
        accessToken,
        createdShowtime.id,
        showtime.cinemaId,
        showtime.basePriceVnd,
      )
    } catch (error) {
      throw new Error(`Đã lưu suất chiếu #${createdShowtime.id}, nhưng chưa tạo được sơ đồ ghế: ${error.message}`)
    }
    const [catalogMovies, schedules] = await Promise.all([getCatalogMovies('ALL'), getShowtimes()])
    setShowtimeRecords(schedules)
    setMovies(mapCatalogMovies(catalogMovies, schedules))
  }

  const saveStaff = async (event) => {
    event.preventDefault()
    setApiError('')
    if (accessToken) {
      setBusy(true)
      try {
        await createStaffRequest(accessToken, { ...staffForm, cinemaId: Number(staffForm.cinemaId) })
        setStaffMembers(await listStaff(accessToken))
      } catch (error) {
        setApiError(error.message)
        setBusy(false)
        return
      }
      setBusy(false)
    } else {
      setStaffMembers((current) => [...(current || []), {
        email: staffForm.email,
        full_name: staffForm.fullName,
        role_code: staffForm.roleCode,
        cinema_id: Number(staffForm.cinemaId),
        status: 'ACTIVE',
      }])
    }
    setShowStaffForm(false)
    setStaffForm({ fullName: '', email: '', password: '', roleCode: 'STAFF_CASHIER', cinemaId: '1' })
  }

  const disableStaff = async (email) => {
    setApiError('')
    if (accessToken) {
      try {
        await disableStaffRequest(accessToken, email)
        setStaffMembers(await listStaff(accessToken))
      } catch (error) {
        setApiError(error.message)
      }
      return
    }
    setStaffMembers((current) => (current || []).map((staff) => staff.email === email ? { ...staff, status: 'DISABLED' } : staff))
  }

  const pricePerSeat = seatInventory?.length ? Number(seatInventory[0].price_vnd) : 95000

  return (
    <div className="app-shell">
      {!protectedView && <header className="site-header">
        <div className="header-inner">
          <button className="brand" type="button" onClick={goHome} aria-label="Cinema Club - về trang chủ">
            <span className="brand-mark"><Icon name="ticket-perforated-fill" /></span>
            <span className="brand-copy">CINEMA<span>CLUB</span></span>
          </button>
          <nav className="main-nav" aria-label="Điều hướng chính">
            <button type="button" className={view === 'home' ? 'nav-link active' : 'nav-link'} onClick={goHome}>Phim</button>
            <button type="button" className="nav-link" onClick={() => document.getElementById('cinema-selector')?.focus()}>Rạp chiếu</button>
            <button type="button" className="nav-link" onClick={() => setView('my-tickets')}>Vé của tôi</button>
          </nav>
          <div className="header-actions">
            <label className="cinema-picker">
              <Icon name="geo-alt" />
              <select id="cinema-selector" value={cinema} onChange={(event) => setCinema(event.target.value)} aria-label="Chọn rạp">
              {cinemas.map((activeCinema) => <option key={activeCinema.id} value={activeCinema.name}>{activeCinema.name}</option>)}
              </select>
              <Icon name="chevron-down" className="picker-chevron" />
            </label>
            <button type="button" className="account-button" onClick={() => accessToken ? setView('my-tickets') : openLogin('customer')} aria-label="Tài khoản và vé">
              <Icon name="person-circle" /><span>{authUser?.fullName || 'Đăng nhập'}</span>
            </button>
          </div>
        </div>
      </header>}

      <main>
        {(view === 'restricted' || (view === 'admin' && !canAccessAdmin) || (view === 'staff' && !canAccessStaff)) && (
          <section className="content-wrap simple-page">
            <div className="eyebrow"><span className="eyebrow-line" /> KHU VỰC CÓ BẢO VỆ</div>
            <h1>Đăng nhập để tiếp tục</h1>
            <p>Khu vực này chỉ dành cho tài khoản có đúng quyền quản trị hoặc nhân viên.</p>
            <button type="button" className="button button-gold" onClick={() => openLogin(view === 'staff' ? 'staff' : 'admin')}>Đăng nhập</button>
          </section>
        )}
        {view === 'home' && (
          <>
            <section className="hero-section">
              <div className="hero-copy">
                <div className="eyebrow"><span className="eyebrow-line" /> TRẢI NGHIỆM ĐIỆN ẢNH ĐỈNH CAO</div>
                <h1>Đêm nay,<br /><span>ra rạp nhé?</span></h1>
                <p>{nowPlayingMovies[0] ? `Đang chiếu: ${nowPlayingMovies[0].title}. Khám phá phim mới nhất tại rạp.` : 'Khám phá những phim đang chiếu tại rạp.'}</p>
                <button type="button" className="button button-gold" onClick={() => document.getElementById('movie-list')?.scrollIntoView({ behavior: 'smooth' })}>
                  Khám phá phim <Icon name="arrow-right" />
                </button>
                <div className="hero-proof"><span><strong>{moviePageInfo.totalResults.toLocaleString('vi-VN')}</strong> phim đang chiếu từ TMDB</span></div>
              </div>
              <div className="hero-art" aria-label="Poster phim đang chiếu">
                {nowPlayingMovies[0]?.posterUrl && <img className="hero-feature-poster" src={nowPlayingMovies[0].posterUrl} alt="" aria-hidden="true" />}
                <div className="hero-orbit orbit-one" /><div className="hero-orbit orbit-two" />
                <div className="hero-moon" /><div className="hero-mountain mountain-back" /><div className="hero-mountain mountain-front" />
                <div className="hero-art-caption"><span>ĐANG CHIẾU</span><strong>{nowPlayingMovies[0]?.title || (tmdbLoading ? 'ĐANG TẢI...' : 'CINEMA CLUB')}</strong><small>NOW PLAYING · TMDB</small></div>
                <div className={`hero-agent ${agentOpen ? 'hero-agent-open' : ''}`}>
                  {agentOpen ? (
                    <section className="agent-panel" aria-label="Trợ lý phim AI" aria-live="polite">
                      <header className="agent-header">
                        <div>
                          <span className="agent-status-dot" />
                          <strong>Trợ lý điện ảnh</strong>
                          <small>TMDB AI Agent</small>
                        </div>
                        <button type="button" className="agent-close" aria-label="Đóng trợ lý phim" onClick={() => setAgentOpen(false)}><Icon name="x-lg" /></button>
                      </header>
                      <div className="agent-messages">
                        {agentMessages.map((message, index) => (
                          <div className={`agent-message agent-message-${message.role}`} key={`${message.role}-${index}`}>
                            {message.role === 'assistant' && <span className="agent-avatar"><Icon name="robot" /></span>}
                            <div className="agent-message-content">
                              <p>{message.text}</p>
                              {message.model === 'gemini-3.5-flash-lite' && <small className="agent-model-note">Đang dùng model dự phòng do Gemini 3.8 quá tải</small>}
                            </div>
                          </div>
                        ))}
                        {agentBooking && <BookingAssistantCard
                          booking={agentBooking}
                          onChooseMovie={selectAgentBookingMovie}
                          onChooseShowtime={selectAgentBookingShowtime}
                          onToggleSeat={toggleAgentBookingSeat}
                          onHoldSeats={holdAgentBookingSeats}
                          onCancelHold={cancelAgentBookingHold}
                          onConfirmPayment={confirmAgentDemoPayment}
                          onRestart={startAgentBooking}
                        />}
                        {agentLoading && <div className="agent-message agent-message-assistant"><span className="agent-avatar"><Icon name="robot" /></span><p className="agent-thinking"><i /><i /><i /></p></div>}
                      </div>
                      <div className="agent-suggestions">
                        {[
                          ['Nội dung phim này?', 'Nội dung'],
                          ['Diễn viên chính?', 'Diễn viên'],
                          ['Đạo diễn là ai?', 'Đạo diễn'],
                          ['Đặt vé phim đang chiếu', 'Đặt vé'],
                        ].map(([question, label]) => (
                          <button type="button" key={question} onClick={() => setAgentInput(question)}>{label}</button>
                        ))}
                      </div>
                      <form className="agent-form" onSubmit={sendAgentMessage}>
                        <label className="sr-only" htmlFor="agent-question">Hỏi trợ lý về phim</label>
                        <input id="agent-question" value={agentInput} onChange={(event) => setAgentInput(event.target.value)} placeholder="Hỏi về phim, diễn viên..." autoComplete="off" />
                        <button type="submit" aria-label="Gửi câu hỏi" disabled={!agentInput.trim() || agentLoading}><Icon name="send-fill" /></button>
                      </form>
                    </section>
                  ) : (
                    <button type="button" className="agent-launcher" aria-label="Mở trợ lý hỏi đáp phim" aria-expanded="false" onClick={() => setAgentOpen(true)}>
                      <span className="agent-launcher-icon"><Icon name="robot" /></span>
                      <span><strong>Hỏi về phim</strong><small>AI · TMDB</small></span>
                      <Icon name="chat-dots" />
                    </button>
                  )}
                </div>
              </div>
            </section>

            <section className="movie-section content-wrap" id="movie-list">
              <div className="section-heading">
                <div><div className="eyebrow"><span className="eyebrow-line" /> {search.trim() ? 'TÌM KIẾM PHIM' : 'PHIM ĐANG CHIẾU'}</div><h2>{search.trim() ? <>Kết quả <span>tìm kiếm</span></> : <>Chọn phim <span>hay</span></>}</h2></div>
                <div className="section-tools">
                  <label className="search-box"><Icon name="search" /><input value={search} onChange={(event) => {
                    const value = event.target.value
                    setSearch(value)
                    setMoviePage(1)
                    setTmdbError('')
                    setTmdbMovies([])
                  }} placeholder="Tìm phim trên TMDB..." aria-label="Tìm phim trên TMDB" /></label>
                </div>
              </div>
              {search.trim()
                ? <p className="movie-source-note">{search.trim().length < 2 ? 'Nhập ít nhất 2 ký tự để tìm trực tiếp trên TMDB.' : 'Thông tin phim và poster lấy từ TMDB. Lịch chiếu cần được rạp cấu hình riêng.'}</p>
                : <p className="movie-source-note">Đang chiếu tại rạp · {moviePageInfo.totalResults.toLocaleString('vi-VN')} phim từ TMDB</p>}
              <a className="tmdb-attribution" href="https://www.themoviedb.org/" target="_blank" rel="noreferrer">
                <img src="https://www.themoviedb.org/assets/v4/logos/v2/blue_long_2-9665a76b1ae401a510ec1e0ca40ddcb3b0cfe45f1d51b77a308fea0845885648.svg" alt="TMDB" />
                <span>This product uses the TMDB API but is not endorsed, certified, or otherwise approved by TMDB.</span>
              </a>
              {tmdbError && <p className="inline-error" role="alert">{tmdbError}</p>}
              {tmdbLoading
                ? <div className="empty-state" role="status"><Icon name="hourglass-split" /><p>Đang tìm phim trên TMDB...</p></div>
                : filteredMovies.length > 0 ? <div className="movie-grid">
                {filteredMovies.map((movie) => <MovieCard key={movie.id} movie={movie} onChoose={openBooking} onDetail={openMovieDetail} />)}
              </div> : !tmdbError && <div className="empty-state"><Icon name="film" /><p>{search.trim() ? 'TMDB không tìm thấy phim phù hợp.' : 'Hiện chưa có phim đang chiếu.'}</p></div>}
              {!tmdbLoading && !tmdbError && moviePageInfo.totalPages > 1 && <nav className="movie-pagination" aria-label="Phân trang danh sách phim">
                <button type="button" className="button button-quiet" disabled={moviePage <= 1} onClick={() => { setMoviePage((page) => page - 1); document.getElementById('movie-list')?.scrollIntoView({ behavior: 'smooth' }) }}><Icon name="arrow-left" /> Trang trước</button>
                <span aria-live="polite">Trang <strong>{moviePageInfo.page}</strong> / {moviePageInfo.totalPages}</span>
                <button type="button" className="button button-quiet" disabled={moviePage >= moviePageInfo.totalPages} onClick={() => { setMoviePage((page) => page + 1); document.getElementById('movie-list')?.scrollIntoView({ behavior: 'smooth' }) }}>Trang sau <Icon name="arrow-right" /></button>
              </nav>}
            </section>
          </>
        )}

        {view === 'movie-detail' && (
          <section className="movie-detail-page">
            {movieDetailLoading
              ? <div className="movie-detail-loading content-wrap"><div className="empty-state"><Icon name="hourglass-split" /><p>Đang tải thông tin phim...</p></div></div>
              : movieDetailError
                ? <div className="movie-detail-loading content-wrap"><div className="empty-state"><Icon name="film" /><h2>Không tìm thấy trang phim</h2><p>{movieDetailError}</p><button type="button" className="button button-gold" onClick={goHome}>Về trang chủ</button></div></div>
                : selectedMovieDetail && (
                  <>
                    <div className="movie-detail-hero">
                      {selectedMovieDetail.posterUrl && <img className="movie-detail-backdrop-image" src={selectedMovieDetail.posterUrl} alt="" aria-hidden="true" referrerPolicy="no-referrer" />}
                      <div className="movie-detail-hero-overlay" />
                      <div className="movie-detail-hero-inner content-wrap">
                        <button type="button" className="back-link detail-back-link" onClick={goHome}><Icon name="arrow-left" /> Quay lại danh sách</button>
                        <div className="movie-detail-hero-grid">
                          <div className="movie-detail-feature-poster">
                            {selectedMovieDetail.posterUrl
                              ? <img src={selectedMovieDetail.posterUrl} alt={`Poster ${selectedMovieDetail.title}`} referrerPolicy="no-referrer" />
                              : <><span className="poster-art" aria-hidden="true">{selectedMovieDetail.art}</span><span className="poster-title">{selectedMovieDetail.original}</span></>}
                          </div>
                          <div className="movie-detail-hero-copy">
                            <div className="eyebrow"><span className="eyebrow-line" /> {selectedMovieDetail.source === 'tmdb' ? 'DỮ LIỆU TMDB' : 'CINEMA CLUB'}</div>
                            <h1>{selectedMovieDetail.title}</h1>
                            {selectedMovieDetail.original && selectedMovieDetail.original !== selectedMovieDetail.title && <p className="movie-detail-original-title">{selectedMovieDetail.original}</p>}
                            <div className="movie-detail-badges">
                              {selectedMovieDetail.year && <span>{selectedMovieDetail.year}</span>}
                              {selectedMovieDetail.rating && <span>{selectedMovieDetail.rating}</span>}
                              {selectedMovieDetail.genre && <span>{selectedMovieDetail.genre}</span>}
                            </div>
                            <div className="movie-detail-score">
                              <span className="score-ring"><Icon name="star-fill" /></span>
                              <div><strong>{selectedMovieDetail.tmdbRating ? selectedMovieDetail.tmdbRating.toFixed(1) : '—'}</strong><small>/10 TMDB</small></div>
                              {selectedMovieDetail.voteCount > 0 && <p>{selectedMovieDetail.voteCount.toLocaleString('vi-VN')} lượt đánh giá</p>}
                            </div>
                            <p className="movie-detail-lead">{selectedMovieDetail.overview || 'Thông tin giới thiệu đang được cập nhật.'}</p>
                            <div className="movie-detail-cta">
                              {selectedMovieDetail.source === 'tmdb'
                                ? selectedMovieDetail.times?.length > 0
                                  ? <button type="button" className="button button-gold" onClick={() => openBooking(selectedMovieDetail, selectedMovieDetail.times[0], selectedMovieDetail.showtimeIds?.[0])}><Icon name="ticket-perforated" /> Đặt vé ngay</button>
                                  : <button type="button" className="button button-gold" onClick={goHome}><Icon name="ticket-perforated" /> Tìm suất chiếu</button>
                                : selectedMovieDetail.times?.length > 0
                                  ? <button type="button" className="button button-gold" onClick={() => openBooking(selectedMovieDetail, selectedMovieDetail.times[0], selectedMovieDetail.showtimeIds?.[0])}><Icon name="ticket-perforated" /> Đặt vé ngay</button>
                                  : null}
                              <button type="button" className="button button-quiet" onClick={goHome}>Xem thêm phim</button>
                            </div>
                          </div>
                        </div>
                      </div>
                    </div>
                    <section className="movie-detail-content content-wrap">
                      <div className="movie-detail-info panel">
                        <div className="eyebrow"><span className="eyebrow-line" /> THÔNG TIN PHIM</div>
                        <h2>Giới thiệu</h2>
                        <p>{selectedMovieDetail.overview || 'Nội dung chi tiết của phim hiện chưa được cung cấp.'}</p>
                        <dl className="movie-detail-dl">
                          <div><dt>Tên gốc</dt><dd>{selectedMovieDetail.originalTitle || selectedMovieDetail.original || 'Đang cập nhật'}</dd></div>
                          <div><dt>Năm phát hành</dt><dd>{selectedMovieDetail.year || 'Đang cập nhật'}</dd></div>
                          <div><dt>Thể loại</dt><dd>{selectedMovieDetail.genre || 'Đang cập nhật'}</dd></div>
                          {selectedMovieDetail.duration > 0 && <div><dt>Thời lượng</dt><dd>{selectedMovieDetail.duration} phút</dd></div>}
                          {selectedMovieDetail.source === 'tmdb' && <div><dt>TMDB ID</dt><dd>{selectedMovieDetail.id}</dd></div>}
                        </dl>
                      </div>
                      <aside className="movie-detail-showtimes panel">
                        <div className="eyebrow"><span className="eyebrow-line" /> LỊCH CHIẾU</div>
                        <h2>Suất chiếu tại rạp</h2>
                        <p>Lịch chiếu được cập nhật theo dữ liệu suất chiếu của rạp.</p>
                        <div className="movie-detail-cinema"><Icon name="geo-alt" /><div><strong>{cinema}</strong><small>Chọn rạp tại thanh điều hướng</small></div></div>
                        {selectedMovieDetail.times?.length > 0
                          ? <div className="showtime-list detail-showtime-list">{selectedMovieDetail.times.map((time, index) => <button type="button" key={selectedMovieDetail.showtimeIds?.[index] || time} onClick={() => openBooking(selectedMovieDetail, time, selectedMovieDetail.showtimeIds?.[index])}>{time}</button>)}</div>
                          : <p>Chưa có suất chiếu cho phim này.</p>}
                        <p className="secure-note"><Icon name="shield-check" /> Dữ liệu phim được cung cấp bởi TMDB</p>
                      </aside>
                    </section>
                  </>
                )}
          </section>
        )}

        {view === 'booking' && selectedMovie && (
          <section className="booking-page content-wrap">
            <button className="back-link" type="button" onClick={goHome}><Icon name="arrow-left" /> Quay lại danh sách phim</button>
            <div className="booking-title-row"><div><div className="eyebrow"><span className="eyebrow-line" /> ĐẶT VÉ TRỰC TUYẾN</div><h1>{bookingStep === 'success' ? 'Vé của bạn đã sẵn sàng' : selectedMovie.title}</h1></div>
              <div className="booking-steps"><span className={bookingStep === 'seats' ? 'step active' : 'step done'}>01 <small>CHỌN GHẾ</small></span><i /><span className={bookingStep === 'payment' ? 'step active' : bookingStep === 'success' ? 'step done' : 'step'}>02 <small>THANH TOÁN</small></span><i /><span className={bookingStep === 'success' ? 'step active' : 'step'}>03 <small>HOÀN TẤT</small></span></div>
            </div>
            {bookingStep === 'seats' && <div className="booking-layout">
              <div className="seat-panel panel">
                <div className="screen-label"><span /> MÀN HÌNH <span /></div>
                <div className="screen-curve" />
                <div className="seat-map" role="group" aria-label="Chọn ghế">
                  {seatRows.map((row) => <div className="seat-row" key={row}><span className="row-label">{row}</span>{Array.from({ length: 10 }, (_, index) => {
                    const seat = `${row}${index + 1}`
                    const remoteSeat = seatInventory?.find((item) => item.seat_label === seat || item.seatLabel === seat)
                    const unavailable = !seatInventory || !remoteSeat || remoteSeat.status !== 'AVAILABLE'
                    const selected = selectedSeats.includes(seat)
                    return <button key={seat} type="button" disabled={unavailable} aria-pressed={selected} aria-label={`Ghế ${seat}, ${unavailable ? 'đã bán' : selected ? 'đang chọn' : 'còn trống'}`} className={`seat ${unavailable ? 'sold' : selected ? 'chosen' : ''}`} onClick={() => toggleSeat(seat)}>{index + 1}</button>
                  })}<span className="row-label">{row}</span></div>)}
                </div>
                {seatInventory === null && <p className="seat-note" role="status">Đang tải sơ đồ ghế từ booking-service...</p>}
                <div className="seat-legend"><span><i className="legend-seat" /> Còn trống</span><span><i className="legend-seat picked" /> Đang chọn</span><span><i className="legend-seat unavailable" /> Đã bán</span></div>
                <div className="seat-note"><Icon name="info-circle" /> Chọn ghế bằng chuột hoặc phím Tab + Enter</div>
              </div>
              <aside className="booking-summary panel">
                <div className="summary-head"><span>THÔNG TIN SUẤT CHIẾU</span><span className="rating-tag">{selectedMovie.rating}</span></div>
                <h3>{selectedMovie.title}</h3>
                <p className="muted-line"><Icon name="geo-alt" /> {cinema}</p>
                {bookingShowtimes.length > 0
                  ? <label className="booking-showtime-field"><span><Icon name="calendar3" /> Chọn suất chiếu</span><select aria-label="Chọn suất chiếu" value={String(selectedMovie.showtimeId)} onChange={changeBookingShowtime} disabled={busy}>{bookingShowtimes.map((showtime) => <option key={showtime.id} value={showtime.id}>{formatShowtimeDate(showtime.starts_at)} · {showtime.auditorium_name}</option>)}</select></label>
                  : <p className="muted-line"><Icon name="calendar3" /> {selectedMovie.scheduledAt ? formatShowtimeDate(selectedMovie.scheduledAt) : 'Ngày chiếu'} · <strong>{selectedTime}</strong></p>}
                <p className="muted-line"><Icon name="badge-3d" /> {selectedMovie.auditoriumName} · 2D Phụ đề</p>
                <div className="summary-divider" />
                <div className="summary-row"><span>Ghế đã chọn</span><strong>{selectedSeats.length ? selectedSeats.join(', ') : 'Chưa chọn'}</strong></div>
                <div className="summary-row"><span>Giá vé</span><strong>{pricePerSeat.toLocaleString('vi-VN')}đ / ghế</strong></div>
                <div className="summary-divider" />
                <div className="summary-total"><span>Tổng cộng</span><strong>{(selectedSeats.length * pricePerSeat).toLocaleString('vi-VN')}đ</strong></div>
                {selectedSeats.length > 0 && <p className="hold-timer"><Icon name="clock-history" /> Giữ ghế còn {Math.floor(holdSeconds / 60)}:{String(holdSeconds % 60).padStart(2, '0')}</p>}
                <div className="booking-actions"><button type="button" className="button button-quiet" disabled={busy} onClick={cancelBooking}>Hủy</button><button type="button" className="button button-gold" disabled={!selectedSeats.length || holdSeconds === 0 || busy} onClick={continueToPayment}>{busy ? 'Đang giữ ghế...' : 'Thanh toán'} <Icon name="arrow-right" /></button></div>
                {apiError && <p className="inline-error" role="alert">{apiError}</p>}
                <p className="secure-note"><Icon name="shield-check" /> Giao dịch demo an toàn</p>
              </aside>
            </div>}
            {bookingStep === 'payment' && <div className="payment-layout panel">
              <div className="payment-details"><div className="payment-icon"><Icon name="ticket-perforated" /></div><div className="eyebrow"><span className="eyebrow-line" /> BƯỚC 2 — THANH TOÁN</div><h2>Xác nhận đặt vé</h2><p>Bạn đang đặt <strong>{selectedSeats.length} ghế</strong> cho phim <strong>{selectedMovie.title}</strong> lúc <strong>{selectedTime}</strong>.</p><div className="demo-warning"><Icon name="info-circle-fill" /><span><strong>Thanh toán mô phỏng</strong><br />Đây là bản demo — không có khoản tiền nào bị trừ.</span></div><div className="payment-total"><span>Tổng thanh toán</span><strong>{(selectedSeats.length * pricePerSeat).toLocaleString('vi-VN')}đ</strong></div>{apiError && <p className="inline-error" role="alert">{apiError}</p>}<div className="payment-actions"><button type="button" className="button button-quiet" disabled={busy} onClick={cancelBooking}>Hủy</button><button type="button" className="button button-gold" disabled={busy} onClick={completePayment}>{busy ? 'Đang xác nhận...' : 'Xác nhận thanh toán'} <Icon name="arrow-right" /></button></div></div>
              <div className="ticket-preview"><div className={`mini-poster ${selectedMovie.gradient}`}><span>{selectedMovie.art}</span><small>{selectedMovie.original}</small></div><div className="ticket-preview-copy"><span>VÉ XEM PHIM</span><strong>{selectedMovie.title}</strong><small>{cinema}</small><small>Hôm nay · {selectedTime}</small><small>Ghế {selectedSeats.join(', ')}</small></div><div className="ticket-perforation" /></div>
            </div>}
            {bookingStep === 'success' && booking && <div className="success-panel panel"><div className="success-icon"><Icon name="check-lg" /></div><div className="eyebrow"><span className="eyebrow-line" /> ĐẶT VÉ THÀNH CÔNG</div><h2>Hẹn gặp bạn ở rạp!</h2><p className="success-copy">Mã đặt vé <strong>{booking.reference}</strong> · {booking.movie} · {booking.time}</p><div className="issued-ticket"><div><span>MÃ VÉ DEMO</span><strong>{booking.code}</strong></div><div><span>GHẾ</span><strong>{booking.seats.join(', ')}</strong></div><div className="fake-qr" aria-label="Mã QR minh họa"><span /><span /><span /><span /><span /><span /><span /><span /><span /></div></div><p className="demo-disclaimer">Demo payment — không có khoản tiền nào bị trừ.</p><div className="success-actions"><button type="button" className="button button-gold" onClick={() => setView('my-tickets')}>Xem vé của tôi <Icon name="arrow-right" /></button><button type="button" className="button button-quiet" onClick={goHome}>Về trang chủ</button></div></div>}
          </section>
        )}

        {view === 'my-tickets' && <section className="content-wrap simple-page"><button className="back-link" type="button" onClick={goHome}><Icon name="arrow-left" /> Về trang chủ</button><div className="eyebrow"><span className="eyebrow-line" /> TÀI KHOẢN CỦA BẠN</div><h1>Vé của tôi</h1>{booking ? <div className="issued-ticket my-ticket"><div><span>MÃ ĐẶT VÉ</span><strong>{booking.reference}</strong></div><div><span>{booking.movie}</span><strong>{booking.time} · Ghế {booking.seats.join(', ')}</strong></div><div><span>MÃ VÉ</span><strong>{booking.code}</strong></div></div> : <div className="empty-state"><Icon name="ticket" /><h3>Chưa có vé nào</h3><p>Vé sau khi đặt sẽ xuất hiện tại đây.</p><button className="button button-gold" type="button" onClick={goHome}>Khám phá phim</button></div>}</section>}

        {view === 'admin' && canAccessAdmin && <AdminDashboard movies={movies} showtimes={showtimeRecords} cinemas={cinemas} activeTab={adminTab} setActiveTab={setAdminTab} onCreateShowtime={createShowtime} accessToken={accessToken} staffMembers={staffMembers} onAddStaff={() => setShowStaffForm(true)} onDisableStaff={disableStaff} apiError={apiError} onEnterStaff={goToStaff} onExit={goHome} />}
        {view === 'staff' && canAccessStaff && <StaffDashboard activeTab={staffTab} setActiveTab={setStaffTab} cinema={cinema} ticketInput={ticketInput} setTicketInput={setTicketInput} onValidate={validateTicket} message={ticketMessage} onCounterChoose={openBooking} liveMode isAdmin={authUser?.roles.includes('ADMIN')} onExit={goHome} />}
      </main>

      {showStaffForm && <div className="modal-backdrop" role="presentation"><form className="movie-modal panel" onSubmit={saveStaff}><div className="modal-heading"><div><div className="eyebrow"><span className="eyebrow-line" /> PHÂN QUYỀN THEO RẠP</div><h2>Thêm nhân viên</h2></div><button type="button" className="icon-button" onClick={() => setShowStaffForm(false)} aria-label="Đóng"><Icon name="x-lg" /></button></div><label>Họ tên<input required maxLength="120" value={staffForm.fullName} onChange={(event) => setStaffForm({ ...staffForm, fullName: event.target.value })} /></label><label>Email<input required type="email" value={staffForm.email} onChange={(event) => setStaffForm({ ...staffForm, email: event.target.value })} /></label><label>Mật khẩu tạm thời<input required type="password" minLength="10" value={staffForm.password} onChange={(event) => setStaffForm({ ...staffForm, password: event.target.value })} /></label><div className="form-grid"><label>Vai trò<select value={staffForm.roleCode} onChange={(event) => setStaffForm({ ...staffForm, roleCode: event.target.value })}><option value="STAFF_CASHIER">Thu ngân</option><option value="STAFF_CHECKER">Soát vé</option></select></label><label>Mã rạp<input type="number" min="1" value={staffForm.cinemaId} onChange={(event) => setStaffForm({ ...staffForm, cinemaId: event.target.value })} /></label></div>{apiError && <p className="inline-error" role="alert">{apiError}</p>}<div className="modal-actions"><button type="button" className="button button-quiet" onClick={() => setShowStaffForm(false)}>Hủy</button><button type="submit" className="button button-gold" disabled={busy}>{busy ? 'Đang lưu...' : 'Tạo tài khoản'}</button></div></form></div>}

      {loginOpen && <div className="modal-backdrop" role="presentation"><form className="movie-modal panel" onSubmit={submitLogin}><div className="modal-heading"><div><div className="eyebrow"><span className="eyebrow-line" /> XÁC THỰC TÀI KHOẢN</div><h2>Đăng nhập</h2></div><button type="button" className="icon-button" onClick={() => setLoginOpen(false)} aria-label="Đóng"><Icon name="x-lg" /></button></div><p className="login-intro">Backend xác thực vai trò và phạm vi rạp trước khi cho phép thao tác.</p><label>Email<input type="email" required autoComplete="username" value={loginForm.email} onChange={(event) => setLoginForm({ ...loginForm, email: event.target.value })} /></label><label>Mật khẩu<input type="password" required autoComplete="current-password" value={loginForm.password} onChange={(event) => setLoginForm({ ...loginForm, password: event.target.value })} /></label>{loginRole === 'customer' && <div className="demo-account-options"><span>Tài khoản demo:</span><button type="button" onClick={() => setLoginForm({ email: 'customer@cinema.demo', password: 'CinemaCustomer!123' })}>Khách hàng</button></div>}{loginError && <p className="inline-error" role="alert">{loginError}</p>}<div className="modal-actions">{loginRole === 'customer' && <button type="button" className="button button-quiet" onClick={continueAsDemo}>Chỉ xem giao diện demo</button>}<button type="submit" className="button button-gold" disabled={busy}>{busy ? 'Đang đăng nhập...' : 'Đăng nhập'}</button></div></form></div>}

      {!protectedView && <footer className="site-footer"><div className="footer-inner"><button className="brand footer-brand" type="button" onClick={goHome}><span className="brand-mark"><Icon name="ticket-perforated-fill" /></span><span className="brand-copy">CINEMA<span>CLUB</span></span></button><span>© 2025 Cinema Club. Một thế giới điện ảnh trong tầm tay.</span><div><a href="#movie-list">Điều khoản</a><a href="#movie-list">Hỗ trợ</a></div></div></footer>}

    </div>
  )
}

function BookingAssistantCard({
  booking,
  onChooseMovie,
  onChooseShowtime,
  onToggleSeat,
  onHoldSeats,
  onCancelHold,
  onConfirmPayment,
  onRestart,
}) {
  const availableSeats = booking.seats?.filter((seat) => seat.status === 'AVAILABLE') || []
  const selectedTotal = availableSeats
    .filter((seat) => booking.selectedSeats?.includes(seat.seat_label))
    .reduce((total, seat) => total + Number(seat.price_vnd || 0), 0)

  return (
    <div className="agent-message agent-message-assistant agent-booking-message">
      <span className="agent-avatar"><Icon name="ticket-perforated" /></span>
      <div className="agent-booking-card">
        {booking.step === 'loading-movies' && <p role="status">Đang tìm phim đang chiếu và suất còn mở bán...</p>}
        {booking.step === 'movies' && <>
          <strong>Chọn phim</strong>
          <div className="agent-booking-movies">
            {booking.movies.slice(0, 12).map((movie) => (
              <button type="button" key={movie.id} onClick={() => onChooseMovie(movie)}>
                {movie.posterUrl && <img src={movie.posterUrl} alt="" />}
                <span>{movie.title}</span>
              </button>
            ))}
          </div>
        </>}
        {booking.step === 'showtimes' && <>
          <strong>Suất chiếu · {booking.movie.title}</strong>
          {booking.error && <p className="agent-booking-error" role="alert">{booking.error}</p>}
          <div className="agent-booking-options">
            {booking.showtimes.map((showtime) => (
              <button type="button" key={showtime.id} onClick={() => onChooseShowtime(showtime)}>
                <span>{formatShowtimeDate(showtime.starts_at)}</span>
                <small>{showtime.cinema_name} · {showtime.auditorium_name} · {Number(showtime.base_price_vnd).toLocaleString('vi-VN')}đ</small>
              </button>
            ))}
          </div>
          <button type="button" className="agent-booking-quiet" onClick={onRestart}>Chọn phim khác</button>
        </>}
        {booking.step === 'loading-seats' && <p role="status">Đang tải sơ đồ ghế...</p>}
        {booking.step === 'seats' && <>
          <strong>{booking.movie.title} · {formatShowtimeDate(booking.showtime.starts_at)}</strong>
          <small>{booking.showtime.cinema_name} · {booking.showtime.auditorium_name}</small>
          <div className="agent-seat-grid" role="group" aria-label="Chọn ghế trong chat">
            {booking.seats.map((seat) => {
              const isAvailable = seat.status === 'AVAILABLE'
              const isSelected = booking.selectedSeats.includes(seat.seat_label)
              const maxed = booking.selectedSeats.length >= 8 && !isSelected
              return (
                <button
                  type="button"
                  key={seat.seat_label}
                  disabled={!isAvailable || maxed}
                  aria-pressed={isSelected}
                  aria-label={`Ghế ${seat.seat_label}, ${!isAvailable ? 'không còn trống' : isSelected ? 'đang chọn' : 'còn trống'}`}
                  className={isSelected ? 'selected' : ''}
                  onClick={() => onToggleSeat(seat.seat_label)}
                >
                  {seat.seat_label}
                </button>
              )
            })}
          </div>
          {booking.error && <p className="agent-booking-error" role="alert">{booking.error}</p>}
          <div className="agent-booking-footer">
            <span>{booking.selectedSeats.length
              ? `${booking.selectedSeats.join(', ')} · ${selectedTotal.toLocaleString('vi-VN')}đ`
              : 'Chọn tối đa 8 ghế'}</span>
            <button type="button" disabled={!booking.selectedSeats.length} onClick={onHoldSeats}>
              Giữ ghế & thanh toán
            </button>
          </div>
          <button type="button" className="agent-booking-quiet" onClick={onRestart}>Chọn suất khác</button>
        </>}
        {booking.step === 'holding' && <p role="status">Đang giữ ghế với booking backend...</p>}
        {booking.step === 'payment' && <>
          <strong>Thanh toán mô phỏng · {booking.hold.totalVnd.toLocaleString('vi-VN')}đ</strong>
          <p>Đơn {booking.hold.reference} · giữ ghế đến {formatShowtimeDate(booking.hold.expiresAt)}.</p>
          <img className="agent-payment-qr" src={booking.qrCode} alt={`QR demo cho đơn ${booking.hold.reference}`} />
          <small className="agent-demo-note">QR demo để kiểm thử luồng, không phải mã chuyển khoản và không trừ tiền.</small>
          {booking.error && <p className="agent-booking-error" role="alert">{booking.error}</p>}
          <div className="agent-booking-footer">
            <button type="button" className="agent-booking-danger" onClick={onCancelHold}>Hủy đơn</button>
            <button type="button" onClick={onConfirmPayment}>Xác nhận thanh toán demo</button>
          </div>
        </>}
        {booking.step === 'checking-payment' && <p role="status">Đang hỏi backend trạng thái thanh toán và chờ phát hành vé...</p>}
        {booking.step === 'cancelling' && <p role="status">Đang hủy đơn và trả ghế...</p>}
        {booking.step === 'tickets' && <>
          <strong>Backend đã xác nhận · Vé điện tử</strong>
          <p>{booking.receipt.movie} · {booking.receipt.time}</p>
          <p>Ghế {booking.receipt.seats.join(', ')} · Đơn {booking.receipt.reference}</p>
          <div className="agent-issued-tickets">
            {booking.ticketQrs.map(({ ticketCode, qrCode }) => (
              <div key={ticketCode}>
                <img src={qrCode} alt={`Mã QR vé ${ticketCode}`} />
                <strong>{ticketCode}</strong>
              </div>
            ))}
          </div>
          <small>Đưa mã QR hoặc mã vé cho nhân viên soát vé tại rạp.</small>
          <button type="button" className="agent-booking-quiet" onClick={onRestart}>Đặt vé khác</button>
        </>}
      </div>
    </div>
  )
}

function MovieCard({ movie, onChoose, onDetail }) {
  const isTmdbMovie = movie.source === 'tmdb'
  const tmdbRating = typeof movie.tmdbRating === 'number' ? movie.tmdbRating.toFixed(1) : null
  return <article className="movie-card">
    <div className={`movie-poster ${movie.gradient}`}>
      {movie.posterUrl && <img className="movie-poster-image" src={movie.posterUrl} alt={`Poster ${movie.title}`} loading="lazy" referrerPolicy="no-referrer" onError={(event) => { event.currentTarget.hidden = true }} />}
      <span className="movie-badge">{movie.badge}</span>
      {!movie.posterUrl && <span className="poster-art" aria-hidden="true">{movie.art}</span>}
      <span className="poster-title">{movie.original}</span>
      <span className="poster-rating">{isTmdbMovie ? tmdbRating || '—' : movie.rating}</span>
      <button type="button" className="poster-play" aria-label={`Xem giới thiệu ${movie.title}`} onClick={() => onDetail(movie)}><Icon name="play-fill" /></button>
    </div>
    <div className="movie-info"><div className="movie-title-row"><h3><button type="button" className="movie-title-link" onClick={() => onDetail(movie)}>{movie.title}</button></h3><span><Icon name="star-fill" /> {tmdbRating ? `${tmdbRating}/10` : '—'}</span></div><p>{movie.genre || 'Thể loại chưa có'}{movie.duration ? <> <i /> {movie.duration} phút</> : ''}{movie.year ? <> <i /> {movie.year}</> : ''}</p>
      <div className="showtime-label">SUẤT CHIẾU <span>· {movie.badge === 'ĐANG CHIẾU' ? 'HÔM NAY' : 'MỞ BÁN SỚM'}</span></div>
      {movie.times?.length > 0
        ? <div className="showtime-list">{movie.times.slice(0, 4).map((time, index) => <button type="button" key={movie.showtimeIds?.[index] || time} onClick={() => onChoose(movie, time, movie.showtimeIds?.[index])}>{time}</button>)}</div>
        : <p className="tmdb-movie-note">Chưa có suất chiếu được thêm</p>}
      {movie.voteCount > 0 && <p className="tmdb-movie-note">{movie.voteCount.toLocaleString('vi-VN')} lượt đánh giá TMDB</p>}
    </div>
  </article>
}

function AdminDashboard({ movies, showtimes, cinemas, activeTab, setActiveTab, onCreateShowtime, accessToken, staffMembers, onAddStaff, onDisableStaff, apiError, onEnterStaff, onExit }) {
  const tabs = [{ id: 'overview', icon: 'grid-1x2', label: 'Tổng quan' }, { id: 'movies', icon: 'film', label: 'Phim' }, { id: 'showtimes', icon: 'calendar2-week', label: 'Suất chiếu' }, { id: 'staff', icon: 'people', label: 'Nhân viên & quyền' }]
  const [showtimeModalOpen, setShowtimeModalOpen] = useState(false)
  const [auditoriums, setAuditoriums] = useState([])
  const [showtimeError, setShowtimeError] = useState('')
  const [savingShowtime, setSavingShowtime] = useState(false)
  const [tmdbMovieOptions, setTmdbMovieOptions] = useState([])
  const [tmdbLoading, setTmdbLoading] = useState(false)
  const [scheduleForm, setScheduleForm] = useState({
    tmdbMovieId: '',
    cinemaId: '',
    auditoriumName: '',
    startsAt: '',
    basePriceVnd: '95000',
  })

  useEffect(() => {
    if (!showtimeModalOpen || !scheduleForm.cinemaId) return undefined
    let active = true
    getAuditoriums(scheduleForm.cinemaId)
      .then((rooms) => {
        if (!active) return
        setAuditoriums(rooms)
        setScheduleForm((current) => ({ ...current, auditoriumName: current.auditoriumName || rooms[0]?.name || '' }))
      })
      .catch((error) => {
        if (active) setShowtimeError(error.message)
      })
    return () => { active = false }
  }, [showtimeModalOpen, scheduleForm.cinemaId])

  useEffect(() => {
    if (!showtimeModalOpen) return undefined
    const controller = new AbortController()
    let active = true
    getAllNowPlayingMovies({ signal: controller.signal })
      .then((page) => {
        if (!active) return
        const options = page.results.map((movie, index) => mapTmdbMovie(movie, index, true))
        setTmdbMovieOptions(options)
        setScheduleForm((current) => ({
          ...current,
          tmdbMovieId: options.some((movie) => String(movie.id) === current.tmdbMovieId)
            ? current.tmdbMovieId
            : String(options[0]?.id || ''),
        }))
      })
      .catch((error) => {
        if (active && error.name !== 'AbortError') setShowtimeError(error.message)
      })
      .finally(() => {
        if (active) setTmdbLoading(false)
      })
    return () => {
      active = false
      controller.abort()
    }
  }, [showtimeModalOpen])

  const openShowtimeModal = () => {
    const start = new Date(Date.now() + 60 * 60 * 1000)
    start.setMinutes(Math.ceil(start.getMinutes() / 30) * 30, 0, 0)
    const localStart = new Date(start.getTime() - start.getTimezoneOffset() * 60000).toISOString().slice(0, 16)
    setShowtimeError('')
    setAuditoriums([])
    setTmdbMovieOptions([])
    setTmdbLoading(true)
    setScheduleForm({
      tmdbMovieId: '',
      cinemaId: String(cinemas[0]?.id || ''),
      auditoriumName: '',
      startsAt: localStart,
      basePriceVnd: '95000',
    })
    setShowtimeModalOpen(true)
  }

  const selectedTmdbMovie = tmdbMovieOptions.find((movie) => String(movie.id) === scheduleForm.tmdbMovieId)

  const submitShowtime = async (event) => {
    event.preventDefault()
    setShowtimeError('')
    if (!accessToken) {
      setShowtimeError('Đăng nhập bằng tài khoản quản trị để tạo suất chiếu.')
      return
    }
    if (!selectedTmdbMovie) {
      setShowtimeError('Hãy chọn một phim đang chiếu từ TMDB.')
      return
    }

    setSavingShowtime(true)
    try {
      await onCreateShowtime({
        tmdbMovie: selectedTmdbMovie,
        cinemaId: Number(scheduleForm.cinemaId),
        auditoriumName: scheduleForm.auditoriumName,
        startsAt: scheduleForm.startsAt,
        basePriceVnd: Number(scheduleForm.basePriceVnd),
      })
      setShowtimeModalOpen(false)
    } catch (error) {
      setShowtimeError(error.message)
    } finally {
      setSavingShowtime(false)
    }
  }

  return <div className="workspace content-wrap">
    <aside className="workspace-sidebar">
      <div className="workspace-label">QUẢN LÝ RẠP</div>
      {tabs.map((tab) => <button type="button" key={tab.id} className={activeTab === tab.id ? 'workspace-nav active' : 'workspace-nav'} onClick={() => setActiveTab(tab.id)}><Icon name={tab.icon} />{tab.label}{tab.id === 'staff' && <Icon name="chevron-right" className="workspace-arrow" />}</button>)}
      <div className="sidebar-bottom"><span className="online-dot" /> Hệ thống đang hoạt động<br /><small>Cinema Club · v0.1 demo</small></div>
    </aside>
    <section className="workspace-main">
      <div className="workspace-top">
        <div><div className="eyebrow"><span className="eyebrow-line" /> TRANG QUẢN TRỊ</div><h1>{tabs.find((tab) => tab.id === activeTab)?.label}</h1></div>
        <div className="workspace-top-actions"><button type="button" className="button button-quiet" onClick={onEnterStaff}>Giao diện nhân viên</button><button type="button" className="button button-quiet" onClick={onExit}>Trang phim</button><div className="user-pill"><span className="user-avatar">AD</span><span><strong>Quản trị viên</strong><small>Quản lý rạp</small></span></div></div>
      </div>
      {activeTab === 'overview' && <>
        <div className="metric-grid">
          <Metric icon="ticket-perforated" label="VÉ HÔM NAY" value="248" change="+12.8%" />
          <Metric icon="cash-stack" label="DOANH THU DEMO" value="23.56M" change="+8.2%" />
          <Metric icon="camera-reels" label="SUẤT CHIẾU" value={showtimes.length} change="1 rạp · 5 phòng" />
          <Metric icon="people" label="NHÂN VIÊN" value="18" change="Đang hoạt động" />
        </div>
        <div className="admin-content-grid">
          <div className="data-panel panel">
            <div className="panel-title"><div><h3>Suất chiếu đã lưu</h3><p>Lịch chiếu được lấy trực tiếp từ MySQL.</p></div><button type="button" className="more-button" onClick={() => setActiveTab('showtimes')}>Xem tất cả <Icon name="arrow-right" /></button></div>
            <div className="showtime-admin-list">{showtimes.slice(0, 5).map((showtime) => <div className="showtime-admin-row" key={showtime.id}><span className="admin-film-swatch poster-new"><Icon name="film" /></span><span><strong>{showtime.movie_title}</strong><small>{showtime.auditorium_name} · {showtime.runtime_minutes} phút</small></span><strong>{formatShowtimeDate(showtime.starts_at)}</strong><span className="status-pill status-green">Đang mở bán</span></div>)}</div>
          </div>
          <div className="quick-panel panel"><h3>Truy cập nhanh</h3><p>Các tác vụ thường dùng</p><button type="button" onClick={openShowtimeModal}><Icon name="calendar-plus" /> Tạo suất từ phim đang chiếu <Icon name="arrow-right" /></button><button type="button" onClick={() => setActiveTab('staff')}><Icon name="person-plus" /> Phân quyền nhân viên <Icon name="arrow-right" /></button><div className="access-note"><Icon name="shield-lock" /><span>Quản lý quyền truy cập<br /><small>Phân quyền theo vai trò và rạp</small></span></div></div>
        </div>
      </>}
      {activeTab === 'movies' && <div className="data-panel panel"><div className="panel-title"><div><h3>Phim đã đồng bộ từ TMDB</h3><p>{movies.length} phim trong danh mục · nội dung phim lấy từ API.</p></div><button className="button button-gold" type="button" onClick={openShowtimeModal}><Icon name="calendar-plus" /> Tạo suất chiếu</button></div>{movies.length > 0 ? <div className="table-responsive"><table className="data-table"><thead><tr><th>TÊN PHIM</th><th>TMDB ID</th><th>THỂ LOẠI</th><th>THỜI LƯỢNG</th><th>TRẠNG THÁI</th></tr></thead><tbody>{movies.map((movie) => <tr key={movie.id}><td><strong>{movie.title}</strong><small>{movie.original}</small></td><td>{movie.tmdbId || '—'}</td><td>{movie.genre || '—'}</td><td>{movie.duration} phút</td><td><span className="status-pill status-green">{movie.badge}</span></td></tr>)}</tbody></table></div> : <div className="empty-state"><Icon name="film" /><p>Chưa có phim được đồng bộ. Tạo suất chiếu để chọn phim đang chiếu từ TMDB.</p></div>}</div>}
      {activeTab === 'showtimes' && <div className="data-panel panel">
        <div className="panel-title"><div><h3>Quản lý suất chiếu</h3><p>{showtimes.length} suất · {cinemas.length} rạp đang hoạt động · 5 phòng chiếu</p></div><button type="button" className="button button-gold" onClick={openShowtimeModal}><Icon name="plus-lg" /> Tạo suất chiếu</button></div>
        {apiError && <p className="inline-error" role="alert">{apiError}</p>}
        {showtimes.length > 0
          ? <div className="showtime-admin-list">{showtimes.map((showtime) => <div className="showtime-admin-row" key={showtime.id}><span className="admin-film-swatch poster-new"><Icon name="film" /></span><span><strong>{showtime.movie_title}</strong><small>{showtime.cinema_name} · {showtime.auditorium_name} · {showtime.runtime_minutes} phút</small></span><strong>{formatShowtimeDate(showtime.starts_at)}</strong><span className="status-pill status-green">Đang mở bán</span></div>)}</div>
          : <div className="empty-state"><Icon name="calendar-x" /><p>Chưa có suất chiếu nào trong MySQL.</p></div>}
      </div>}
      {activeTab === 'staff' && <div className="data-panel panel"><div className="panel-title"><div><h3>Nhân viên & phân quyền</h3><p>Quyền được giới hạn theo vai trò và rạp được phân công.</p></div><button className="button button-gold" type="button" onClick={onAddStaff}><Icon name="person-plus" /> Thêm nhân viên</button></div>{apiError && <p className="inline-error" role="alert">{apiError}</p>}{staffMembers === null ? <div className="empty-state"><p>Đang tải danh sách nhân viên…</p></div> : staffMembers.length === 0 ? <div className="empty-state"><p>Chưa có nhân viên để hiển thị.</p></div> : <div className="table-responsive"><table className="data-table"><thead><tr><th>NHÂN VIÊN</th><th>VAI TRÒ</th><th>RẠP ĐƯỢC GÁN</th><th>TRẠNG THÁI</th></tr></thead><tbody>{staffMembers.map((staff) => <tr key={staff.email}><td><strong>{staff.full_name}</strong><small>{staff.email}</small></td><td><span className="role-chip">{staff.role_code === 'STAFF_CHECKER' ? 'Soát vé' : 'Thu ngân'}</span></td><td>Rạp #{staff.cinema_id}</td><td>{staff.status === 'DISABLED' ? <span className="status-pill status-amber">Tạm khóa</span> : <button className="staff-disable" type="button" onClick={() => onDisableStaff(staff.email)}>Khóa tài khoản</button>}</td></tr>)}</tbody></table></div>}</div>}
    </section>
    {showtimeModalOpen && <div className="modal-backdrop" role="presentation" onMouseDown={(event) => { if (event.target === event.currentTarget && !savingShowtime) setShowtimeModalOpen(false) }}>
      <form className="movie-modal panel" onSubmit={submitShowtime}>
        <div className="modal-heading"><div><div className="eyebrow"><span className="eyebrow-line" /> QUẢN LÝ LỊCH CHIẾU</div><h2>Tạo suất chiếu</h2></div><button type="button" className="icon-button" onClick={() => setShowtimeModalOpen(false)} aria-label="Đóng"><Icon name="x-lg" /></button></div>
        <label>Phim đang chiếu ({tmdbLoading ? 'đang tải...' : tmdbMovieOptions.length})<select required value={scheduleForm.tmdbMovieId} onChange={(event) => setScheduleForm({ ...scheduleForm, tmdbMovieId: event.target.value })} disabled={tmdbLoading || tmdbMovieOptions.length === 0}><option value="">{tmdbLoading ? 'Đang tải phim từ TMDB...' : 'Chọn phim đang chiếu'}</option>{tmdbMovieOptions.map((movie) => <option key={movie.id} value={movie.id}>{movie.title}{movie.year ? ` (${movie.year})` : ''}</option>)}</select></label>
        {!tmdbLoading && tmdbMovieOptions.length === 0 && !showtimeError && <p className="inline-error" role="status">TMDB hiện không trả về phim đang chiếu.</p>}
        <label>Rạp<select required value={scheduleForm.cinemaId} onChange={(event) => setScheduleForm({ ...scheduleForm, cinemaId: event.target.value })}><option value="">Chọn rạp</option>{cinemas.map((activeCinema) => <option key={activeCinema.id} value={activeCinema.id}>{activeCinema.name}</option>)}</select></label>
        <div className="form-grid"><label>Phòng chiếu<select required value={scheduleForm.auditoriumName} onChange={(event) => setScheduleForm({ ...scheduleForm, auditoriumName: event.target.value })}><option value="">Chọn phòng</option>{auditoriums.map((room) => <option key={room.id} value={room.name}>{room.name}</option>)}</select></label><label>Giá vé (VND)<input type="number" min="1000" step="1000" required value={scheduleForm.basePriceVnd} onChange={(event) => setScheduleForm({ ...scheduleForm, basePriceVnd: event.target.value })} /></label></div>
        <label>Ngày giờ bắt đầu (giờ địa phương của rạp)<input type="datetime-local" required value={scheduleForm.startsAt} onChange={(event) => setScheduleForm({ ...scheduleForm, startsAt: event.target.value })} /></label>
        <p className="access-note"><Icon name="info-circle" /> Danh sách đầy đủ phim đang chiếu lấy từ TMDB. Giờ được lưu đúng như đã chọn; thời lượng phim 120 phút, lịch trùng phòng sẽ bị từ chối và báo lỗi.</p>
        {showtimeError && <p className="inline-error" role="alert">{showtimeError}</p>}
        <div className="modal-actions"><button type="button" className="button button-quiet" onClick={() => setShowtimeModalOpen(false)}>Hủy</button><button type="submit" className="button button-gold" disabled={savingShowtime || tmdbLoading || !tmdbMovieOptions.length || !auditoriums.length}>{savingShowtime ? 'Đang lưu...' : 'Lưu suất chiếu'}</button></div>
      </form>
    </div>}
  </div>
}

function Metric({ icon, label, value, change }) {
  return <div className="metric-card panel"><div className="metric-top"><span className="metric-icon"><Icon name={icon} /></span><span className="metric-change">{change}</span></div><span className="metric-label">{label}</span><strong>{value}</strong></div>
}

function StaffDashboard({ activeTab, setActiveTab, cinema, ticketInput, setTicketInput, onValidate, message, onCounterChoose, liveMode, isAdmin, onExit }) {
  const tabs = [{ id: 'overview', icon: 'grid-1x2', label: 'Tổng quan' }, { id: 'validate', icon: 'qr-code-scan', label: 'Soát vé' }, { id: 'counter', icon: 'cash-register', label: 'Bán vé tại quầy' }]
  return <div className="workspace content-wrap"><aside className="workspace-sidebar"><div className="workspace-label">CÔNG CỤ NHÂN VIÊN</div>{tabs.map((tab) => <button type="button" key={tab.id} className={activeTab === tab.id ? 'workspace-nav active' : 'workspace-nav'} onClick={() => setActiveTab(tab.id)}><Icon name={tab.icon} />{tab.label}</button>)}<div className="sidebar-bottom"><span className="online-dot" /> Đang làm việc<br /><small>{cinema}</small></div></aside><section className="workspace-main"><div className="workspace-top"><div><div className="eyebrow"><span className="eyebrow-line" /> KHU VỰC NHÂN VIÊN</div><h1>{tabs.find((tab) => tab.id === activeTab)?.label}</h1></div><div className="workspace-top-actions"><button type="button" className="button button-quiet" onClick={onExit}>Trang phim</button><div className="user-pill"><span className={`user-avatar ${isAdmin ? '' : 'staff-avatar'}`}>{isAdmin ? 'AD' : 'NV'}</span><span><strong>{isAdmin ? 'Quản trị viên' : 'Nhân viên'}</strong><small>{cinema}</small></span></div></div></div>
    {activeTab === 'overview' && <><div className="metric-grid"><Metric icon="ticket-perforated" label="VÉ HÔM NAY" value="248" change="+12.8%" /><Metric icon="cash-stack" label="DOANH THU CA" value="4.28M" change="Hôm nay" /><Metric icon="camera-reels" label="SUẤT CHIẾU TIẾP THEO" value="19:10" change="Phòng 04" /><Metric icon="qr-code-scan" label="ĐÃ SOÁT VÉ" value="76" change="Trong ca" /></div><div className="staff-welcome panel"><div><div className="eyebrow"><span className="eyebrow-line" /> CA LÀM VIỆC · 14:00–22:00</div><h2>{isAdmin ? 'Xin chào, quản trị viên!' : 'Xin chào, nhân viên!'}</h2><p>Rạp đang có 3 suất chiếu trong 2 giờ tới. Chúc bạn một ca làm hiệu quả.</p><div className="staff-quick-actions"><button className="button button-gold" type="button" onClick={() => setActiveTab('validate')}><Icon name="qr-code-scan" /> Soát vé</button><button className="button button-quiet" type="button" onClick={() => setActiveTab('counter')}><Icon name="cash-register" /> Bán vé tại quầy</button></div></div><div className="staff-illustration"><Icon name="ticket-perforated-fill" /></div></div></>}
    {activeTab === 'validate' && <div className="validate-layout"><form className="validate-panel panel" onSubmit={onValidate}><div className="validation-graphic"><Icon name="qr-code-scan" /></div><div className="eyebrow"><span className="eyebrow-line" /> KIỂM TRA VÉ</div><h2>Quét hoặc nhập mã vé</h2><p>Nhập mã trên vé điện tử để xác nhận khách vào rạp.</p><label htmlFor="ticket-code">Mã vé</label><div className="ticket-input-row"><input id="ticket-code" value={ticketInput} onChange={(event) => setTicketInput(event.target.value)} placeholder="VD: CINE-839205" autoComplete="off" /><button className="button button-gold" type="submit">Kiểm tra <Icon name="arrow-right" /></button></div>{message && <div className={`validation-message ${message.type}`} role="status"><Icon name={message.type === 'success' ? 'check-circle-fill' : 'exclamation-circle-fill'} />{message.text}</div>}{!liveMode && <div className="validation-hint"><Icon name="lightbulb" /> Mã demo thử: <button type="button" onClick={() => setTicketInput('CINE-839205')}>CINE-839205</button> hoặc <button type="button" onClick={() => setTicketInput('CINE-427610')}>CINE-427610</button></div>}</form><aside className="validate-side panel"><h3>Quy trình soát vé</h3><ol><li><span>01</span><div><strong>Nhập mã vé</strong><small>Quét QR hoặc nhập mã thủ công</small></div></li><li><span>02</span><div><strong>Kiểm tra trạng thái</strong><small>Hệ thống xác minh vé hợp lệ</small></div></li><li><span>03</span><div><strong>Xác nhận vào rạp</strong><small>Vé chỉ được sử dụng một lần</small></div></li></ol><div className="scope-tag"><Icon name="shield-check" /> Quyền: Soát vé · {cinema}</div></aside></div>}
    {activeTab === 'counter' && <div className="data-panel panel"><div className="panel-title"><div><h3>Bán vé tại quầy</h3><p>Phim và suất chiếu đồng bộ từ catalog backend.</p></div></div><div className="counter-movie-list">{movies.filter((movie) => movie.times.length > 0).map((movie) => <div className="counter-movie" key={movie.id}><span className={`admin-film-swatch ${movie.gradient}`}><Icon name="film" /></span><span><strong>{movie.title}</strong><small>{movie.genre} · {movie.duration} phút</small></span><span className="counter-time">{movie.times[0]} <small>{movie.times.length} suất</small></span><button type="button" className="button button-quiet" onClick={() => onCounterChoose(movie, movie.times[0], movie.showtimeIds[0])}>Chọn suất <Icon name="arrow-right" /></button></div>)}</div>{movies.every((movie) => movie.times.length === 0) && <div className="empty-state"><Icon name="calendar-x" /><p>Chưa có suất chiếu khả dụng từ catalog.</p></div>}<div className="access-note"><Icon name="info-circle" /><span>Bán vé tại quầy<br /><small>Suất chiếu và phim lấy từ catalog backend.</small></span></div></div>}
  </section></div>
}

export default App
