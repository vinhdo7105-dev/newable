# Cinema Ticketing — MVP Design Specification

## 1. Product summary

A responsive cinema ticketing website for customers, with separate staff and administration workspaces. Customers discover films, choose a screening and seats, then complete a clearly labelled simulated payment. Staff sell or validate tickets; administrators maintain cinema operations and access.

**Stack:** ReactJS + Bootstrap 5, Java + Spring Boot, MySQL  
**Working name:** Cinema Ticketing (branding can be replaced)  
**Locale assumptions:** Vietnamese interface, VND prices, `Asia/Ho_Chi_Minh` time zone, one cinema chain with multiple branches.

## 2. MVP scope and assumptions

### Included

- Browse now-showing and upcoming films; view film and screening details.
- Register/sign in, select a branch, screening and seats, and place a booking.
- Simulated payment flow with success and failure outcomes; never represent it as a real gateway transaction.
- Staff workflows for counter sales and ticket validation.
- Admin management of films, branches, auditoriums, seats, screenings, staff accounts and role assignments.
- Basic operational overview (today's screenings, bookings and sales totals).

### Not included in this MVP

Real payment gateway integration, refunds, promotions/loyalty, advanced business analytics, and multiple currencies.

### Product rules to confirm before production

- Seat holds expire after **5 minutes** if payment is not completed.
- A confirmed booking is not cancelled/refunded through the MVP.
- Staff accounts are scoped to assigned branches; administrators have chain-wide access.
- The simulated payment page and receipt must explicitly say **“Demo payment — no money was charged.”**

## 3. Visual design

### Direction

Use a cinematic dark interface with restrained spotlight-gold accents. Keep customer discovery immersive, but make seat prices, screening times and booking actions easy to scan. Use a distinct, consistent management shell for staff and administrators rather than mixing operational tools into customer navigation.

### Color tokens

| Token | Value | Use |
|---|---|---|
| Background | `#0F0F23` | Main page background |
| Surface | `#1B1B30` | Cards, navigation panels |
| Surface muted | `#27273B` | Secondary controls and table headers |
| Primary | `#1E1B4B` | Primary navigation/action surfaces |
| Accent | `#CA8A04` | Main CTA, selected seat, key highlights |
| Text | `#F8FAFC` | Main text on dark surfaces |
| Muted text | `#94A3B8` | Secondary text |
| Border | `#4338CA` | Dividers and component outlines |
| Error | `#EF4444` | Errors and destructive actions |

Use semantic status labels and icons alongside color (available, selected, sold, held); do not rely on color alone. Verify text contrast against its actual surface before implementation, target WCAG AA (4.5:1 for normal text), and retain a visible keyboard focus ring.

### Typography and layout

- **Font:** Inter, with a system sans-serif fallback. Use 16px base body text and approximately 1.5 line height.
- **Customer pages:** centered content, max width around 1200px; film cards in a responsive grid; prominent poster and screening CTA on film details.
- **Seat selection:** show the screen orientation, readable row/seat labels, a legend, total price and a persistent booking summary. On narrow screens, keep the summary accessible without forcing horizontal page scrolling.
- **Management:** desktop sidebar + page header + content area; on mobile, collapse the sidebar into an accessible menu. Use compact tables with clear row actions and mobile card/list fallback.
- **Interaction:** controls have clear hover, pressed, disabled, loading and error states. Use semantic links/buttons, labelled form fields, keyboard-operable seat buttons, descriptive image alt text, and announced validation errors. Honor reduced-motion preferences.
- **Responsive checks:** 375px, 768px, 1024px and 1440px widths.

## 4. Information architecture and screens

### Customer

1. **Home / Movies** — now-showing and upcoming film sections, search/filter, branch selector, account entry.
2. **Film details** — poster, synopsis, runtime, age rating, trailer link if available, branch/date/screening selection.
3. **Choose seats** — seat map, accessible legend, selected seats, price breakdown, hold countdown.
4. **Checkout / Demo payment** — booking summary and explicit demo-payment notice; success/failure states.
5. **Booking confirmation / My tickets** — booking reference, per-seat ticket codes/QR presentation, screening details and status.
6. **Sign in / Register** — labelled fields, inline errors and password visibility control.

### Staff

- **Staff home** — branch context, today's screenings and concise operational totals.
- **Counter sale** — select screening, choose seats, identify customer (optional for counter sale), complete demo payment and issue tickets.
- **Ticket validation** — enter or scan a ticket code, show film/screening/seat and validity, then mark as checked in once.
- **Booking lookup** — search by booking reference or ticket code; read-only booking details.

### Admin

- **Overview** — today's screenings, confirmed tickets and demo sales totals; no advanced analytics in MVP.
- **Movies** — create/edit/archive films and manage status, poster, synopsis, runtime and rating.
- **Cinema setup** — manage branches, auditoriums and seat layouts.
- **Screenings** — create/update screenings, prices and sales availability; prevent overlapping screenings in the same auditorium.
- **Bookings** — search and inspect bookings; no refund/cancel action in MVP.
- **Staff & access** — create/disable staff accounts, assign branch and cashier/checker permissions.

## 5. Roles and authorization

Authorization is enforced by Spring Security on every protected API request. Hiding a button in React is only a UX measure, not an access control. Check both the permission and the resource's branch scope.

| Capability | Customer | Cashier | Ticket checker | Admin |
|---|---:|---:|---:|---:|
| Browse films and screenings | Yes | Yes | Yes | Yes |
| Book tickets for self | Yes | No | No | Optional support lookup only |
| Create counter sale | No | Assigned branches | No | Yes |
| Validate/check in ticket | No | No | Assigned branches | Yes |
| View bookings | Own only | Assigned branches | Ticket validation result only | Chain-wide |
| Manage films/cinemas/screens/seats/screenings | No | No | No | Yes |
| Manage staff and branch assignments | No | No | No | Yes |
| View basic operational overview | No | Assigned branch | Assigned branch (screening context only) | Chain-wide |

Suggested role authorities: `CUSTOMER`, `STAFF_CASHIER`, `STAFF_CHECKER`, `ADMIN`. Staff assignments carry a `cinema_id` scope; `ADMIN` is chain-wide. Prefer separate cashier and checker permissions; a staff member may receive both if explicitly assigned. Disable accounts rather than deleting users referenced by bookings.

## 6. Core user journeys

### Online booking

1. Customer selects a film, branch, date and screening.
2. Client loads the screening's seat availability and price.
3. Customer selects available seats and requests a hold.
4. Server atomically holds all requested seats, creates a pending booking and returns an expiry time. If any seat is no longer available, return a conflict and refresh availability.
5. Customer confirms the demo payment. Server records the payment outcome and, on success, confirms the booking and issues one ticket per seat.
6. On failure or expiry, the booking is not confirmed and held seats are released. Show an actionable error and allow the customer to retry if the hold remains valid.

### Staff ticket validation

1. Staff selects or scans a ticket code.
2. Server checks booking/payment state, screening, branch scope and prior check-in.
3. Valid tickets are marked checked in once; duplicate or invalid attempts return an explicit reason without changing the ticket.

## 7. Data model

All tables use InnoDB, UTC timestamps in storage, foreign keys, and `BIGINT` identifiers (UUIDs are also acceptable if chosen consistently). Store money as integer VND or `DECIMAL`, never floating point. Passwords are stored only as a strong one-way hash.

| Table | Important fields and constraints |
|---|---|
| `users` | `id`, `email` (unique), `password_hash`, `full_name`, `phone`, `status`, timestamps |
| `roles` | `id`, `code` (unique: `CUSTOMER`, `STAFF_CASHIER`, `STAFF_CHECKER`, `ADMIN`) |
| `user_roles` | `user_id`, `role_id`, nullable `cinema_id`; unique assignment; null scope reserved for chain-wide roles |
| `movies` | `id`, `title`, `synopsis`, `runtime_minutes`, `age_rating`, `poster_url`, `status` |
| `cinemas` | `id`, `name`, `address`, `status` |
| `auditoriums` | `id`, `cinema_id`, `name`; unique `(cinema_id, name)` |
| `seats` | `id`, `auditorium_id`, `row_label`, `seat_number`, `seat_type`, `status`; unique `(auditorium_id, row_label, seat_number)` |
| `showtimes` | `id`, `movie_id`, `auditorium_id`, `starts_at`, `ends_at`, `status`; index auditorium/time |
| `showtime_seats` | `id`, `showtime_id`, `seat_id`, `price_vnd`, `status` (`AVAILABLE`, `HELD`, `SOLD`), `hold_booking_id`, `hold_expires_at`; unique `(showtime_id, seat_id)` |
| `bookings` | `id`, unique human-readable `reference`, `customer_id` (nullable for counter sale), `cinema_id`, `status`, `total_vnd`, `expires_at`, timestamps |
| `booking_seats` | `id`, `booking_id`, `showtime_seat_id` (unique), `ticket_code` (unique after issue), `checked_in_at` |
| `payment_attempts` | `id`, `booking_id`, `provider` (`SIMULATED`), `status`, `amount_vnd`, `idempotency_key` (unique), `created_at` |

`showtime_seats` is materialized when a screening is created. Seat reservation must use a transaction and an atomic conditional state change (or row lock) so concurrent customers cannot sell the same seat. Expired holds must be released by a scheduled job and checked synchronously when attempting a new hold. Booking confirmation and marking its seats `SOLD` must commit together.

## 8. API outline

REST JSON is exposed through the gateway under `/api`; return consistent error bodies with a stable `code`, user-safe `message`, and field errors where relevant.

| Method and path | Access | Purpose |
|---|---|---|
| `POST /api/identity/auth/register`, `/api/identity/auth/login` | Public | Customer registration/sign-in; issue JWT |
| `GET /api/catalog/movies`, `/api/catalog/cinemas`, `/api/catalog/showtimes` | Public | Browse catalog and screenings |
| `GET /api/booking/showtimes/{id}/seats` | Public | Seat availability and prices |
| `POST /api/booking/bookings/holds` | Customer / cashier / admin | Hold seats and create pending booking |
| `POST /api/booking/bookings/{reference}/demo-payment` | Owner / scoped cashier / admin | Simulate payment; idempotent |
| `GET /api/booking/bookings/{reference}` | Owner / scoped cashier / admin | Booking lookup |
| `POST /api/booking/staff/tickets/validate` | Checker / admin | Validate and check in a ticket |
| `GET /api/booking/admin/overview` | Admin | Basic chain-wide totals |
| `POST /api/catalog/admin/movies` | Admin | Add a film |
| `GET/POST/PUT /api/identity/admin/staff` | Admin | Manage staff accounts and branch assignments |

Keep admin resource paths consistently RESTful in implementation; the combined path row above summarizes CRUD groups, not a single endpoint.

## 9. Microservice architecture

- **Nginx API gateway:** single frontend entry point; routes `/api/identity`, `/api/catalog`, and `/api/booking` to their owning service.
- **Identity service:** Spring Boot service for customer accounts, login/JWT issuance, roles and branch-scoped staff assignments.
- **Catalog service:** Spring Boot service for movies, cinemas and screenings.
- **Booking service:** Spring Boot service for seat inventory/holds, bookings, simulated payment, tickets, validation and hold expiry.
- **MySQL:** separate `cinema_identity`, `cinema_catalog`, and `cinema_booking` schemas. Services own their schemas; booking keeps the seat inventory it needs rather than relying on cross-service database joins.
- **Authorization:** services validate JWTs and enforce role checks server-side. Staff operations check the cinema scope in the token. React route visibility is only a usability layer.
- **Local orchestration:** Docker Compose starts the frontend, gateway, services and MySQL. Development demo accounts and the shared HMAC signing secret are local-only defaults; replace them before any production deployment.

This separation organizes code by business capability; it adds network, deployment and data-consistency costs compared with a monolith. Keep APIs small and avoid cross-service database access.

## 10. MVP acceptance criteria

- A customer can find a screening, reserve available seats, complete the simulated payment and retrieve valid tickets.
- Two concurrent booking attempts cannot both reserve the same seat.
- An unpaid/expired booking cannot be used to enter a screening; its held seats become available again.
- Staff can perform only assigned operations within assigned branches; a checker cannot manage screenings or staff.
- A ticket can be checked in only once; repeated validation reports that it has already been used.
- Admin can maintain the catalog and staff assignments; invalid or overlapping screening schedules are rejected with a clear message.
- Core flows work by keyboard and at mobile widths; seat state and form errors are communicated without relying on color alone.
