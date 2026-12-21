# TaskFlow

Simple project management for teams: projects, a four-column Kanban board, task assignment, deadlines and in-app notifications. IT Managers also get a management area that answers **who is working on what, what is in progress, what is overdue, who has too many active tasks, and what changed recently**.

The product specification is [`claude.md`](claude.md). The implementation plan and the decisions behind it are in [`docs/implementation-plan.md`](docs/implementation-plan.md).

| | |
|---|---|
| Backend | Java 21 · Spring Boot 4.1 (MVC, Data JPA / Hibernate 7, Security, WebSocket / STOMP, Validation) · PostgreSQL 18 · Flyway · Maven |
| Identity | Keycloak 26.8 — sign-in, registration, passwords and password resets |
| Frontend | React 19 · TypeScript · Vite · React Router · TanStack Query · React Hook Form + Zod · Tailwind CSS 4 · shadcn/ui · dnd-kit · Recharts · Axios |
| Tests | JUnit 5 · Mockito · Testcontainers · Spring Modulith · Vitest · Playwright |

## Run it with Docker

Requirements: Docker Desktop (or Docker Engine with Compose v2).

```bash
cp .env.example .env        # then replace every "change-me" (see Configuration)
docker compose up -d --build
```

Open <http://localhost:8090>. You are sent to Keycloak to sign in; use `APP_BOOTSTRAP_ADMIN_EMAIL` / `APP_BOOTSTRAP_ADMIN_PASSWORD`. That IT Manager account is created in Keycloak and in TaskFlow at the first start. New people register themselves from the sign-in page, or an IT Manager adds them under **Management → Users**.

Keycloak's own admin console is at <http://localhost:8090/auth/admin> (`KEYCLOAK_ADMIN_USER` / `KEYCLOAK_ADMIN_PASSWORD`). You only need it to change realm settings of a realm that already exists, since the realm file is imported just once.

To get a populated app on the first start, set `APP_SEED_DEMO=true` and choose an `APP_SEED_DEMO_PASSWORD` (at least 8 characters) before the first `up`. Demo data is only created when the database has no projects yet. It contains the people from the spec (John Doe, Sarah Smith, Mohammed Ali, David Martin and Emma Wilson, all `firstname.lastname@taskflow.local`), three projects, and tasks in every column, some of them overdue.

The stack puts everything on one origin, so the browser never makes a cross-site request:

| Service | What it does | Port |
|---|---|---|
| `frontend` | nginx serving the built app and proxying `/api` and `/ws` to the backend and `/auth` to Keycloak | `APP_PORT` (8090) |
| `backend` | Spring Boot API, non-root, healthcheck on `/actuator/health` | internal 8080 |
| `keycloak` | Identity provider, realm imported from `docker/keycloak` on first start | `127.0.0.1:KEYCLOAK_PORT` (8091) |
| `keycloak-db` | One-shot job that gives Keycloak its database; does nothing if it already exists | — |
| `db` | PostgreSQL 18, data in the `db-data` volume | `127.0.0.1:DB_PORT` (5433) |

The realm (clients, roles, password policy) is imported only when it does not exist yet. To change it afterwards, edit it in the Keycloak admin console, or delete the realm and restart. The compose file runs Keycloak with `start-dev`, which is right for a local stack; a real deployment uses `start` behind HTTPS with `KC_HOSTNAME` set.

`docker compose down` stops the stack and keeps the data. `docker compose down -v` also deletes the database.

If Docker reports `ports are not available ... bind: An attempt was made to access a socket in a way forbidden by its access permissions`, Windows has reserved that port. You can list the reserved ranges with `netsh interface ipv4 show excludedportrange protocol=tcp`. Choose another port by setting `APP_PORT` and `APP_PUBLIC_URL` in `.env`, then run `docker compose up -d` again.

## Local development

Requirements: JDK 21, Node.js 24, and Docker (for the database and the backend tests).

1. **Database and Keycloak.** Start both from the compose file: `docker compose up -d db keycloak`. PostgreSQL listens on `127.0.0.1:5433` and creates the `taskflow` database, plus `taskflow_e2e` for end-to-end tests. Keycloak listens on `127.0.0.1:8091` under `/auth`, and the Vite dev server proxies `/auth` to it, so the app, the API and sign-in share the `localhost:5173` origin there too.
2. **Backend.** Create `backend/.env` (git-ignored, loaded automatically):

   ```properties
   DB_URL=jdbc:postgresql://localhost:5433/taskflow
   DB_USERNAME=taskflow
   DB_PASSWORD=<POSTGRES_PASSWORD from the root .env>
   KEYCLOAK_ISSUER_URI=http://localhost:5173/auth/realms/taskflow
   KEYCLOAK_INTERNAL_URL=http://localhost:8091/auth
   KEYCLOAK_ADMIN_CLIENT_SECRET=<KEYCLOAK_ADMIN_CLIENT_SECRET from the root .env>
   KEYCLOAK_CONFIRM_CLIENT_SECRET=<KEYCLOAK_CONFIRM_CLIENT_SECRET from the root .env>
   APP_BOOTSTRAP_ADMIN_EMAIL=it.manager@taskflow.local
   APP_BOOTSTRAP_ADMIN_PASSWORD=<choose one>
   APP_SEED_DEMO=true
   APP_SEED_DEMO_PASSWORD=<choose one>
   APP_API_DOCS_ENABLED=true
   ```

   `KEYCLOAK_ISSUER_URI` is the realm as the **browser** reaches it, because that is what Keycloak writes into the tokens it issues; `KEYCLOAK_INTERNAL_URL` is how the backend reaches Keycloak itself. In the Docker stack they differ (`http://localhost:8090/auth/...` and `http://keycloak:8080/auth`); in development they differ because the dev server proxies.

   Then run it:

   ```bash
   cd backend
   ./mvnw spring-boot:run          # Windows: mvnw.cmd spring-boot:run
   ```

   The API listens on <http://localhost:8080>. With `APP_API_DOCS_ENABLED=true`, Swagger UI is at `/swagger-ui.html`.
3. **Frontend.**

   ```bash
   cd frontend
   npm ci
   npm run dev
   ```

   Open <http://localhost:5173>. Vite proxies `/api` and `/ws` to `VITE_BACKEND_URL` (default `http://localhost:8080`) and `/auth` to `VITE_KEYCLOAK_URL` (default `http://localhost:8091`).

The "Forgot password?" link on the sign-in page sends mail through Keycloak, so the mail server belongs to the realm rather than to the backend: set `SMTP_HOST`, `SMTP_USER`, `SMTP_PASSWORD` and `SMTP_FROM` in `.env` and Compose passes them into the realm. Port 587 uses STARTTLS (`SMTP_STARTTLS=true`, the default); port 465 uses implicit TLS, so set `SMTP_SSL=true` and `SMTP_STARTTLS=false` there. Leave `SMTP_HOST` empty to run without mail: "Forgot password?" then fails when it sends, and an IT Manager resets passwords from **Management → Users** instead.

The realm file is only imported into an empty Keycloak database, so changing these variables for a realm that already exists means changing them in the admin console too, under **Realm settings → Email**.

## Configuration

The backend reads environment variables, or `backend/.env` when you run it locally. Docker Compose reads the root `.env` and passes the values on.

| Variable | Default | Purpose |
|---|---|---|
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | `jdbc:postgresql://localhost:5432/taskflow`, `taskflow`, empty | Database connection (backend). |
| `POSTGRES_PASSWORD` | required | Database password (Compose). |
| `KEYCLOAK_ISSUER_URI` | `http://localhost:5173/auth/realms/taskflow` | The realm as the browser reaches it; every access token must name it as its issuer. |
| `KEYCLOAK_INTERNAL_URL` | `http://localhost:8091/auth` | How the backend reaches Keycloak, without the realm path. Blank means the same host as the issuer. |
| `KEYCLOAK_AUDIENCE` | `taskflow-api` | Audience every access token must carry. Blank turns the check off. |
| `KEYCLOAK_WEB_CLIENT_ID`, `KEYCLOAK_ADMIN_CLIENT_ID`, `KEYCLOAK_CONFIRM_CLIENT_ID` | `taskflow-web`, `taskflow-admin`, `taskflow-confirm` | The realm's three clients: the app, account administration, password confirmation. |
| `KEYCLOAK_ADMIN_CLIENT_SECRET`, `KEYCLOAK_CONFIRM_CLIENT_SECRET` | required | Secrets of the two confidential clients. |
| `KEYCLOAK_ADMIN_USER`, `KEYCLOAK_ADMIN_PASSWORD` | `admin`, required | First account of the Keycloak admin console itself (Compose). Not a TaskFlow account. |
| `SMTP_HOST`, `SMTP_PORT` | empty, `587` | Mail server Keycloak sends from (Compose). Empty host means no mail, so "Forgot password?" fails when it sends. |
| `SMTP_USER`, `SMTP_PASSWORD`, `SMTP_FROM` | empty | Mailbox to authenticate as, and the address the mail comes from. Most providers require the two to match. |
| `SMTP_STARTTLS`, `SMTP_SSL` | `true`, `false` | STARTTLS suits port 587; for implicit TLS on port 465, swap them. |
| `APP_PUBLIC_URL` | `http://localhost:8090` | Public URL (Compose). It becomes `APP_FRONTEND_URL`, `APP_ALLOWED_ORIGINS` and the Keycloak issuer. |
| `APP_FRONTEND_URL` | `http://localhost:5173` | Base URL of the app. |
| `APP_ALLOWED_ORIGINS` | `http://localhost:5173` | Comma-separated origins allowed for CORS and WebSocket. |
| `APP_TIMEZONE` | `UTC` | Time zone used to decide "due today" and "overdue". |
| `APP_ROLES_*` | the three shipped roles | The role catalogue: a label, description, rank and permissions per role. See [Adding a role](#adding-a-role). |
| `APP_DEFAULT_ROLE` | `PROJECT_OWNER` | Role for a Keycloak account that carries none of TaskFlow's realm roles, which is what someone who registers themselves gets. It must not grant `MANAGE_ACCOUNTS`. |
| `APP_BOOTSTRAP_ADMIN_EMAIL`, `APP_BOOTSTRAP_ADMIN_PASSWORD`, `APP_BOOTSTRAP_ADMIN_NAME`, `APP_BOOTSTRAP_ADMIN_ROLE` | empty, empty, `IT Manager`, `IT_MANAGER` | First administrator, created in Keycloak and in TaskFlow at startup only while no account can manage accounts. Its role must grant `MANAGE_ACCOUNTS`. It is not recreated after being renamed or deleted; later accounts are managed in the app. |
| `APP_SEED_DEMO`, `APP_SEED_DEMO_PASSWORD` | `false`, empty | Demo data on an empty database. |
| `APP_API_DOCS_ENABLED` | `false` | Expose OpenAPI and Swagger UI. |
| `APP_RATE_LIMIT_ENABLED` | `true` | Rate limit on the password re-entry that confirms an IT Manager's account changes. Keycloak limits sign-in attempts itself. |
| `APP_DEADLINE_SWEEP_ENABLED` | `true` | Deadline and overdue notifications, checked every 15 minutes. |
| `APP_PORT`, `DB_PORT`, `KEYCLOAK_PORT` | `8090`, `5433`, `8091` | Host ports (Compose). |

## Tests

```bash
# Backend: unit tests, integration tests on PostgreSQL (Testcontainers, needs Docker), module boundaries
cd backend && ./mvnw verify

# Frontend: type-check, lint, unit tests, production build
cd frontend && npm run typecheck && npm run lint && npm test && npm run build

# End to end (Playwright). The app must be running, either as dev servers or as the Docker stack.
cd frontend
npx playwright install chromium        # once
E2E_IT_EMAIL=it.manager@taskflow.local E2E_IT_PASSWORD=... npm run e2e
# Against Docker: add E2E_BASE_URL=http://localhost:8090
```

What the tests cover:

- **`definition-of-done.spec.ts`** walks the §45 workflow in three browser sessions (owner, intervenant and IT Manager):
  - Register, log in, create a project, add a member.
  - Create a task in Backlog and assign it. The intervenant gets a real-time notification without reloading.
  - The intervenant moves the task through To Do and In Progress. The IT Manager sees it in Team Activity.
  - The intervenant completes it. The activity log records it and the owner is notified.
- **`board-drag.spec.ts`** checks that a drag and drop survives a reload.
- **`responsive.spec.ts`** opens every page, including the task sheet and the IT Manager pages, at 375, 768 and 1280 px. It fails if a page scrolls sideways and saves screenshots to `frontend/test-results/`.
- **`user-admin.spec.ts`** has the IT Manager add an account (which then signs in), edit it, reset its password and delete it, all recorded in the activity log. A second test checks the error messages: wrong confirmation password, email already taken, and a project owner who can't be deleted.
- The workflow, drag and user-admin tests also fail on any Content-Security-Policy violation. Only the nginx build sends a CSP, so run them against Docker to check it.
- Tests that need an IT Manager (`definition-of-done`, `user-admin` and the management part of `responsive`) are skipped unless `E2E_IT_EMAIL` and `E2E_IT_PASSWORD` are set.
- Sign-in attempts are limited by Keycloak (10 failures in 15 minutes temporarily lock an account), and the password re-entry that confirms an IT Manager's changes is limited here as well. A run that only uses correct passwords is unaffected.
- **Backend integration tests:**
  - A sweep over every endpoint: 401 without a token, and 403 on `/api/management/**` for anyone who isn't an IT Manager.
  - The role × membership permission matrix, plus tampered IDs.
  - Sign-in against a real Keycloak, started with the realm file in Testcontainers: a profile is created on first sign-in, the realm role decides what the account can reach, and a profile from before Keycloak is claimed rather than duplicated.
  - Signing out everywhere: after a password reset, a new role or sign-in email, a deactivation or a deletion, the access token already issued stops working, and Keycloak refuses the old credentials.
  - Account administration: creation, detail and email edits, password resets, deletion that keeps tasks and history, and the guards for project owners, yourself and the last IT Manager.
  - Activity and notification side effects, deadline deduplication, search scoping and management metrics.

Each E2E run creates its own users and projects, so nothing needs resetting.

## Roles and permissions

Authorization runs in the backend services. The UI only hides what the backend would refuse anyway. A denied action returns **403**, a missing record **404**, and changing an ID in a URL never reveals another project's data.

Nothing in the code compares role names. A role is a set of **permissions**, and every guard asks for the
permission it needs, which is what lets you add roles without touching code.

| Permission | What it opens |
|---|---|
| `VIEW_ALL_WORK` | Every project, task and person, whether a member or not: Management → Overview, Team Activity, Workload, Projects, the account list, and search across everything |
| `VIEW_ACTIVITY_LOG` | Management → Activity Logs |
| `MANAGE_ACCOUNTS` | Management → Users: add, edit, reset a password, change a role, deactivate, delete |
| `CREATE_PROJECTS` | Creating a project, becoming its owner |

A role holding none of them can still sign in, see the projects it belongs to and work on its tasks: that is
the floor, not a permission. What the three shipped roles hold:

| | IT_MANAGER | PROJECT_OWNER | MEMBER |
|---|---|---|---|
| `VIEW_ALL_WORK` | ✓ | ✗ | ✗ |
| `VIEW_ACTIVITY_LOG` | ✓ | ✗ | ✗ |
| `MANAGE_ACCOUNTS` | ✓ | ✗ | ✗ |
| `CREATE_PROJECTS` | ✓ | ✓ | ✗ |

Membership of a project is separate from all of this, and is not configurable:

| Action | Sees everything | Project owner | Project member | Others |
|---|---|---|---|---|
| View a project, its board, members, overview and activity | ✓ (read-only) | ✓ | ✓ | 403 |
| Edit or delete a project, add or remove members | only as owner (deleting an account removes that person from every project) | ✓ | ✗ | 403 |
| Create, delete or (re)assign tasks, create tags | only as owner | ✓ | ✗ | 403 |
| Edit or move a task | only as owner or assignee | ✓ any task | ✓ tasks assigned to them | 403 |

### Adding a role

Two steps, no code and no rebuild:

1. **Add a realm role** in Keycloak of exactly that name (admin console → Realm roles → Create role), or add
   it to `docker/keycloak/taskflow-realm.json` before the realm is first imported.
2. **Describe it** under `app.roles` in the backend's configuration:

   ```yaml
   app:
     roles:
       AUDITOR:
         label: Auditor
         description: Reads everything, changes nothing.
         rank: 25
         permissions: [VIEW_ALL_WORK, VIEW_ACTIVITY_LOG]
   ```

   In Docker, pass it as environment variables on the `backend` service instead of editing the image:

   ```
   APP_ROLES_AUDITOR_LABEL=Auditor
   APP_ROLES_AUDITOR_DESCRIPTION=Reads everything, changes nothing.
   APP_ROLES_AUDITOR_RANK=25
   APP_ROLES_AUDITOR_PERMISSIONS_0=VIEW_ALL_WORK
   APP_ROLES_AUDITOR_PERMISSIONS_1=VIEW_ACTIVITY_LOG
   ```

   **If the role's name contains an underscore, bracket it**, or the underscore reads as a separator and
   the role is silently not configured at all:

   ```
   APP_ROLES_[TEAM_LEAD]_LABEL=Team Lead
   APP_ROLES_[TEAM_LEAD]_PERMISSIONS_0=CREATE_PROJECTS
   ```

The role then appears wherever a role is chosen or shown, because the app reads the catalogue from
`GET /api/auth/roles` rather than being built with it. `rank` settles which role wins if an account is
granted several (higher is stronger); it has no other meaning.

The backend refuses to start on a configuration that would lock you out or quietly do nothing: a permission
it does not recognise, a name that cannot be a realm role, no role at all with `MANAGE_ACCOUNTS`, or an
`APP_DEFAULT_ROLE` that is missing or can manage accounts. A realm role with no `app.roles` entry is
ignored, so the realm can serve other applications; and an account whose role is later removed from the
configuration keeps working but permits nothing.

- **Self-registration.** People register on Keycloak's own page. Keycloak grants them no TaskFlow role, so they get `APP_DEFAULT_ROLE` (`PROJECT_OWNER`) until someone changes it. That role may not hold `MANAGE_ACCOUNTS`, or registering would be enough to become an administrator.
- **Account administration** (Management → Users):
  - It needs `MANAGE_ACCOUNTS`, and every change asks for the administrator's own password and is recorded in the activity log. After 10 wrong passwords in 15 minutes, confirmations are refused for a while.
  - Nobody can change their own role, status or password there, or delete themselves. Your own password and sign-in email are changed in Keycloak's account console, linked from your profile.
  - The last active account that can manage accounts can't be demoted, deactivated or deleted, whatever its role is called.
  - A new account gets a starting password chosen by the IT Manager, who shares it with the person. They can change it in the account console.
- **Signing out everywhere.** A password reset, a new role or sign-in email, a deactivation and a deletion end all of that person's sessions at once: their Keycloak sessions, the access tokens already issued, and live notification connections.
- **Deactivating** blocks sign-in and can be undone. **Deleting** is permanent:
  - It is refused for people who own projects, so their projects keep an owner. Deactivate them instead.
  - The person is removed from their projects first. Their tasks become unassigned and each removal is logged.
  - The activity history keeps their name.

## How it works

**Backend.** A modular monolith in `com.xdsdata.taskflow`. Each module exposes services, DTOs and events from its base package and keeps controllers, repositories and internals in sub-packages. Spring Modulith verifies the boundaries in the test suite.

| Module | Responsibility |
|---|---|
| `common` | Security configuration, current user, RFC 9457 error responses, paging, rate limiting, WebSocket configuration |
| `users` | Accounts and profiles |
| `auth` | Keycloak: token checking, identities, account administration, password confirmation |
| `projects` | Projects, members, project access checks |
| `tasks` | Tasks, tags, the board, moves and assignment, demo data |
| `activity` | Activity log, written in the same transaction as the change |
| `notifications` | Recipient rules, deadline sweep, real-time push |
| `dashboard`, `management`, `search` | Read models for the user dashboard, the IT Manager area and search |

- **Authentication.** Keycloak is the identity provider; TaskFlow never sees or stores a password.
  - The browser signs in on Keycloak's own pages with Authorization Code + PKCE, and keeps the access token in memory. Keycloak renews it; the app has no sign-in form, and no sign-in endpoints to attack.
  - The API is an OAuth 2 resource server: it checks each token's signature against the realm's published keys, and its issuer, expiry and `taskflow-api` audience.
  - **Keycloak owns** the email address, the role (one of the realm roles `IT_MANAGER`, `PROJECT_OWNER`, `MEMBER`) and whether an account can sign in at all. All three are read from the token on every request, so a change made in Keycloak reaches TaskFlow with the person's next token. **TaskFlow owns** the display name and job title, and everything the person works on.
  - A TaskFlow profile is created the first time someone signs in. A profile that already exists — one the IT Manager created moments earlier, or one from before Keycloak — is claimed rather than duplicated: by the account's `sub`, or else by a *verified* email address, so an unverified look-alike cannot take over somebody's work.
  - **Signing out everywhere** (a password reset, a new role or sign-in email, deactivation, deletion) ends the Keycloak sessions *and* records the moment on the profile. Access tokens issued up to the end of that second are refused, which closes the gap until a token would have expired on its own.
  - The IT Manager's account administration goes through Keycloak's admin API, as a service account that may only manage users. Each change is made in Keycloak first and in TaskFlow second, so a Keycloak that refuses stops the whole operation with nothing written.
  - Confirming a sensitive change by re-entering a password is checked by Keycloak, counted per user here, and never stored.
- **Real-time notifications:**
  - Notifications are saved in the same transaction as the action.
  - After commit they are pushed over STOMP (`/ws`, `/user/queue/notifications`).
  - The client authenticates the STOMP connection with the same access token. When the user is signed out everywhere, the server closes their connections, and the browser asks Keycloak for a new token or signs out.
  - Only notifications are real-time. Boards refresh on navigation.
- **Kanban ordering.** Cards have floating-point positions. A move sends the card's new neighbours, and the server places it between them. The server renumbers a column only when the gaps get too small.
- **Database.** Flyway migrations live in `backend/src/main/resources/db/migration`. Hibernate only validates the schema. Search uses `pg_trgm` indexes.
- **Privacy (§33).** Only business actions are logged: project, member, task and user-administration changes. Page views, clicks and anything outside the app are never recorded.

**Frontend.** Code is organised by feature:

- `src/features/*`: auth, board, tasks, projects, dashboard, notifications, management, search, profile.
- `src/api`: Axios client that asks Keycloak for the current token and renews it once on a 401, plus the typed endpoints.
- `src/components`: shared UI and shadcn/ui.

Signed-in pages load on demand. Board moves are optimistic and roll back if the server refuses them.

## Project layout

```
├─ claude.md                 product specification
├─ docker-compose.yml        db + backend + frontend
├─ .env.example              Compose settings (copy to .env)
├─ docker/postgres/init/     creates the taskflow_e2e database
├─ docs/                     implementation plan
├─ backend/                  Spring Boot application (Dockerfile, pom.xml, src/)
└─ frontend/                 React application (Dockerfile, nginx.conf, src/, e2e/)
```

Not in the MVP, by design (spec §41): Gantt charts, calendars, custom columns, comments, attachments, time tracking, SSO, email or push notifications, and dark mode.
