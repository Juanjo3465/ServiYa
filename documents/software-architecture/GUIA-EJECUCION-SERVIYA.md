# Serviya project run guide

Reference guide with the commands to start, manage and maintain the project. Services in `docker-compose.yml`:

- **gateway** (Spring Cloud Gateway) — the single API entry point on `:8080`. It routes notifications to `notifications-service` and everything else to the monolith.
- **backend** (Spring Boot, the monolith) + **mysql** (its database).
- **notifications-service** (notifications microservice) + **notifications-mysql** (its own database, schema via Flyway).
- **rabbitmq** — event bus between the monolith and `notifications-service`.
- **frontend** (React + Vite).

Architecture and operation of the microservice: [`microservicios/notifications-service.md`](microservicios/notifications-service.md).

---

## Prerequisite: `.env` file

**Before the first `docker compose up` you must create your `.env`.** The repo versions
`.env.example` (a template with example/dev values), but **not** the real `.env`
(it is in `.gitignore` because it contains secrets). Docker Compose automatically reads the
file named `.env` in the `docker-compose.yml` directory to resolve the
`${...}` variables; without it, variables such as `DB_PASSWORD`, `JWT_SECRET` or `ENCRYPTION_KEY`
(which have no default value) remain empty and startup fails.

```bash
cp .env.example .env      # create your local copy (it is not uploaded to the repo)
```

Then edit `.env` and fill in the real secrets. In addition to `JWT_SECRET` and `ENCRYPTION_KEY`, these are now
**required** (without them startup fails on purpose): `RABBITMQ_PASSWORD`, `NOTIFICATIONS_PAYLOAD_KEY`
(the same for the monolith and `notifications-service`, ≥ 32 random characters), `NOTIFICATIONS_ENCRYPTION_KEY`,
`NOTIFICATIONS_DB_PASSWORD` and `NOTIFICATIONS_MYSQL_ROOT_PASSWORD`. To enable email sending, put your Brevo
key in `EMAIL_API_KEY` (the one in `.env.example` is a placeholder); the email is sent by `notifications-service`.
**Never** put real secrets in `.env.example` — that file is uploaded.

---

## Main commands

These are the two commands you will use 90% of the time. Both start **all services in the background** (`-d`).

### Development

With hot-reload in the backend (Spring Boot DevTools) and in the frontend (Vite HMR):

```bash
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build
```

> **In development the backend takes a while to be ready — wait before testing.** Unlike
> production (which starts an already compiled `.jar` in seconds), in
> development the backend runs `mvn spring-boot:run` on the mounted code: it has to
> resolve dependencies (the first start downloads all of Maven into `maven_repo`, several
> minutes), **compile** and only then start Spring Boot. Until you see
> `Started ServiyaApplication in X seconds` in the log, port `8080` **does not accept
> connections** and Postman/the browser will give "no response" (it is not a bug). Wait for that
> line by following the log:
>
> ```bash
> docker compose -f docker-compose.yml -f docker-compose.dev.yml logs -f backend
> ```
>
> (exit the viewer with `Ctrl+C`, without stopping the container).

### Production

Backend as an optimized `.jar` and frontend compiled and served by Nginx:

```bash
docker compose up -d --build
```

> The `-d` (detached) flag leaves the containers running in the background and returns the terminal to you. `--build` rebuilds the images; you can omit it if you did not change anything that requires a rebuild.

### Chat infrastructure (optional)

```bash
# 1. Chat Redis ACL (chat user, chat:* keys)
set -a; . ./.env; set +a
(cd infra/redis/acl && sh ./render-acl.sh users.coord.acl.tpl users.coord.acl)
docker compose -f docker-compose.yml -f infra/redis/docker-compose.redis.yml up -d redis-coord

# 2. Chat RabbitMQ exchanges and user (vhost /)
./infra/rabbitmq/setup-topology.sh

# 3. Local MinIO/Silo for attachments (phase 3), only when needed
docker compose --profile minio up -d minio minio-init
```

The `chat-attachments` bucket is private; S3 API on `:9000` and console on `:9001` only for
development. See `documents/software-architecture/microservicios/chat/decisiones-infraestructura-implementacion.md`.

---

## Accessing the services

| Service | Development | Production |
|---|---|---|
| API (through the gateway) | http://localhost:8080 | http://localhost:8080 |
| Frontend | http://localhost:5173 | http://localhost:8081 |
| Monolith MySQL (external client) | localhost:3307 | localhost:3307 |
| Notifications MySQL (external client) | localhost:3308 | localhost:3308 |
| RabbitMQ console | http://localhost:15672 | http://localhost:15672 |

> Inside the Docker network, the backend connects to the database using the host `mysql` and the internal port `3306` (not `localhost` or `3307`).
>
> The monolith (`backend`) and `notifications-service` **are no longer published to the host**: all HTTP traffic enters through the
> gateway on `:8080`, so the frontend does not change its URL. Monolith Swagger: http://localhost:8080/swagger-ui.html.

---

## Check status and logs

| Action | Command |
|---|---|
| See which containers are running | `docker compose ps` |
| See **all**, including stopped ones (with their exit code) | `docker compose ps -a` |
| See why a container went down | `docker inspect -f '{{.State.Status}} exit={{.State.ExitCode}}' serviya-mysql` |
| See the logs of all services | `docker compose logs -f` |
| See the logs of one service | `docker compose logs -f backend` |
| See the last 100 lines | `docker compose logs --tail 100 backend` |

> The `-f` (follow) flag keeps showing the logs live. Exit with `Ctrl+C` (this only closes the log viewer, it **does not** stop the containers).

> **If a container shows as `Exited (1)`** and not as `Up`, something failed during
> startup. Look at the end of its log (`docker compose logs --tail 40 <service>`) to
> see the exact error. In the case of `mysql`, an init script that fails (e.g. due to a
> foreign key) aborts the whole initialization and leaves the DB half-done (see the
> "Database" section).

---

## Stop and restart

| Action | Command |
|---|---|
| Stop without removing | `docker compose stop` |
| Start the stopped ones again | `docker compose start` |
| Restart a service | `docker compose restart backend` |
| Stop and remove the containers | `docker compose down` |
| Stop and remove **including the database** | `docker compose down -v` |

> **Be careful with `down -v`**: the `-v` removes the volumes, which **deletes all MySQL data**. Use it only when you want to start the database from scratch.

If you started in **development**, use the same flags to stop:

```bash
docker compose -f docker-compose.yml -f docker-compose.dev.yml down
```

---

## Rebuild after code changes

In **development** you normally do not need to rebuild: hot-reload reflects the changes by itself. You rebuild when you change dependencies (`pom.xml`, `package.json`) or some Dockerfile.

| Action | Command |
|---|---|
| Rebuild and relaunch everything | `docker compose up -d --build` |
| Rebuild only one service | `docker compose up -d --build backend` |
| Rebuild from scratch (without cache) | `docker compose build --no-cache backend` |

---

## Frontend locally (`npm` commands, without Docker)

Everything above starts the frontend **inside Docker** (along with the backend and the DB). But
while you work on the UI it is usually more convenient to run **only the frontend on your machine**
with Node/npm: it starts in seconds, Vite's hot-reload is instantaneous and you do not depend on
rebuilding containers. The frontend still talks to the backend over HTTP, so it is enough
to have the **backend running on `:8080`** (via Docker or however you like) and the frontend can
live outside.

> **Requirement:** have **Node.js 22+** installed on your machine (check with `node -v` and
> `npm -v`). All these commands are run **inside `frontend/serviya/`**:
>
> ```bash
> cd frontend/serviya
> ```

| Action | Command | What it is for |
|---|---|---|
| Install dependencies | `npm install` | Downloads everything to `node_modules/`. Run it the **first time** and every time `package.json` changes. |
| Development server | `npm run dev` | Starts Vite on **http://localhost:5173** with hot-reload (HMR): when you save a file, the browser updates by itself. It is the command you will use 90% of the time. |
| Build for production | `npm run build` | Generates the `dist/` folder with the optimized and minified files (what gets deployed to a real server). |
| Preview the build | `npm run preview` | Serves locally what is in `dist/` to test the result of `npm run build` before deploying. |
| Check the code (linter) | `npm run lint` | Runs ESLint over the whole project and reports style errors or bad practices (unused variables, misused hooks, etc.). |

> **`npm run dev` vs. Docker in development.** Both serve the frontend on `:5173` with
> hot-reload. The difference is where it runs: `npm run dev` uses the Node **on your machine** (faster
> to start, ideal for iterating on the UI); Docker mode runs it **inside a
> container** (closer to production and without needing to install Node locally). Choose
> whichever you prefer; to touch only the frontend, `npm run dev` is the most agile.

> **Which backend does it point to?** The frontend reads the backend URL from the
> `VITE_API_URL` variable; if it is not defined, it uses `http://localhost:8080` by default (see
> `frontend/serviya/src/shared/api.js`). To point to another backend, create a file
> `.env.local` inside `frontend/serviya/` with `VITE_API_URL=http://other-url:port` (the
> frontend variables must start with `VITE_` for Vite to expose them).

---

## Add or update dependencies (backend and frontend)

When you change dependencies you must **relaunch the affected container** for them to be
applied. How to do it depends on the service and the mode (dev/prod), because each one resolves
its dependencies differently.

### Backend (`pom.xml`)

After adding/updating a dependency in `backend/serviya/pom.xml`:

**In development** — the `pom.xml` is mounted and the `maven_repo` volume persists, so it is
enough to **restart the backend**: on restart, `mvn spring-boot:run` resolves the `pom.xml`
again and downloads the new dependency to `maven_repo`. `--build` is not needed:

```bash
docker compose -f docker-compose.yml -f docker-compose.dev.yml restart backend
```

> The first time it starts with the new dependency it **downloads** it (it may take a while).
> Wait to see `Started ServiyaApplication in X seconds` in the log before testing
> (`logs -f backend`).

**In production** — the dependency is compiled into the `.jar` when building the image, so
**you must rebuild** the backend image:

```bash
docker compose up -d --build backend
```

### Frontend (`package.json`) — anonymous volume gotcha

When you **add or update a frontend dependency** (e.g. `react-router-dom`) and you are in
**development**, rebuilding with `--build` **is not enough**. You have to recreate the anonymous
volumes with the `-V` flag (`--renew-anon-volumes`):

```bash
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build -V
```

**Why.** In `docker-compose.dev.yml` the frontend mounts two volumes:

```yaml
volumes:
  - ./frontend/serviya:/app   # your host code (for HMR)
  - /app/node_modules         # anonymous volume that preserves the container's node_modules
```

The bind mount would cover the `node_modules` that the image installs, so the anonymous volume `/app/node_modules` protects it. The problem: that anonymous volume **is created only once and persists between rebuilds**. Even if you rebuild the image with the new dependency, Docker **reuses the old anonymous volume and mounts it on top**, hiding the newly installed package. The typical symptom is Vite showing `Failed to resolve import "<package>"` even though the package is in `package.json`.

The `-V` flag discards the old anonymous volume and repopulates it from the newly built image. It does **not** touch `mysql_data` (it is a named volume), so the database is preserved.

> Equivalent alternative: `docker compose ... down` (without `-v`, so as not to delete the DB) and start again with `--build`. But `-V` is more direct and does not require bringing down the whole stack.

**In production** the frontend is compiled (`npm run build`) and served by Nginx, so there is no
anonymous volume involved: it is enough to **rebuild** the frontend image:

```bash
docker compose up -d --build frontend
```

---

## Database

| Action | Command |
|---|---|
| Enter the MySQL console | `docker compose exec mysql mysql -u root -p` |
| Run a quick query | `docker compose exec mysql mysql -u root -p<password> marketplace_services -e "SELECT COUNT(*) FROM services;"` |
| Run a script manually | `docker compose exec -T mysql mysql -u root -p<password> marketplace_services < mysql/script.sql` |
| Re-run the startup scripts | `docker compose down -v` and then start again |

> The database is called `marketplace_services` (variable `DB_NAME` in `.env`) and the
> root password is `MYSQL_ROOT_PASSWORD` (also in `.env`).

### Apply changes to the SQL scripts after a `git pull`

> **Read this if you just pulled changes from the repo and the DB does not reflect the new data.** The
> `mysql/` scripts run **only when the data volume is empty** (see the
> next section). If you already started the project before, your volume has the old data and
> **a `git pull` or a `--build` does NOT update it** — even if we rename, add or edit
> a `*.sql`, MySQL ignores it because the volume already exists. For the changes to be
> applied you must **delete the MySQL volume and start again** so that init runs from scratch.

**In development** (recommended: delete only the MySQL volume and keep the Maven cache):

```bash
# 1) Pull the changes
git pull

# 2) Delete the MySQL container and data volume (does NOT touch maven_repo)
docker compose -f docker-compose.yml -f docker-compose.dev.yml rm -sf mysql
docker volume rm serviya_mysql_data

# 3) Start again: the mysql/ scripts run again from scratch
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build
```

**In production** (there is no `maven_repo`, so `down -v` is the direct way):

```bash
git pull
docker compose down -v          # removes the containers and ALL volumes (incl. the DB)
docker compose up -d --build    # rebuilds and re-runs the mysql/ scripts
```

> Verify with `docker volume ls` that the volume is named `serviya_mysql_data`
> (`<project>_<volume>`). If the seeds fail when re-run, the `mysql` container
> ends up `Exited (1)` and the DB half-done — look at the log (`logs --tail 40 mysql`) and check the
> "Gotcha" below. Extended detail in **"Reset ONLY the database"**.

### How the scripts in the `mysql/` folder work

- They run **automatically only the first time** the data volume is created
  (when it is empty). On later starts they are **NOT** run again, even if you
  edit or add files. To reapply them you must **delete the volume** (see below).
- They run in **alphabetical/numeric order** by the prefix (`01_`, `02_`, …). That order
  **is** the foreign key dependency order, so it matters:

  | Order | Script | Populates | Depends on |
  |---|---|---|---|
  | `01` | `create_database` | full schema (tables) | — |
  | `02` | `populate_users` | `users` + `user_profiles` | — |
  | `03` | `populate_categories` | `categories` | — |
  | `04` | `populate_services` | `services` (offerer 1) | users, categories |
  | `05` | `populate_addresses` | `addresses` (clients) | users |
  | `06` | `populate_offerer_profiles` | offerer 1 profile + availability | users |
  | `07` | `populate_service_availabilities` | availability per service | services |
  | `08` | `populate_service_requests` | `service_requests` (8 rows) | services, users, addresses |
  | `09` | `populate_service_feedback` | `service_feedback` (only COMPLETED) | service_requests |

- **Golden rule when adding/editing a seed:** a table can only be populated **after**
  the tables it points to via FK. If you need to insert before the referenced table
  exists, do NOT use `SET FOREIGN_KEY_CHECKS=0` (it generates orphan data):
  better renumber the file so it runs in the correct order.
- **`address_line`, `document_number` and `phone_number` are `VARBINARY`** (PII encrypted
  with AES-256-GCM at runtime). Even so they can be **seeded in plain text**: the
  backend's `PiiAttributeConverter`, when reading, detects that it is not valid ciphertext and
  returns the value as-is. That is why the seeds insert these fields in cleartext.

> **Gotcha — an init script that fails aborts EVERYTHING.** If any `*.sql` in `mysql/`
> errors out (typically an FK that is not satisfied), the `mysql` container ends with
> `Exited (1)` and leaves the volume **half-initialized**. On the next start the
> volume is no longer empty, so the scripts are **not** run again and the DB
> stays incomplete forever. The way out: fix the script and **delete the volume again**
> (`down -v` or the quick reset below).

### Reset ONLY the database (without re-downloading Maven)

`docker compose down -v` deletes **all** the volumes, including `maven_repo` (the backend's dependency
cache). That forces the backend to re-download all of Maven on the next
start (several minutes). If you only want to **reapply the seeds**, delete
only the MySQL volume:

```bash
# 1) Remove the mysql container and its data volume (keeps maven_repo)
docker compose -f docker-compose.yml -f docker-compose.dev.yml rm -sf mysql
docker volume rm serviya_mysql_data

# 2) Start again: the mysql init runs again from scratch
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d
```

> The volume name is `serviya_mysql_data` (`<project>_<volume>`). Confirm it with
> `docker volume ls`. Since the backend is not recreated, its `maven_repo` is preserved and
> startup is much faster.

---

## Enter a container

Useful for inspecting or debugging from inside.

| Service | Command |
|---|---|
| Backend | `docker compose exec backend bash` |
| Frontend (Nginx / Alpine) | `docker compose exec frontend sh` |
| MySQL | `docker compose exec mysql bash` |

---

## Useful checks

| Action | Command |
|---|---|
| Validate the Nginx configuration (frontend in production) | `docker compose exec frontend nginx -t` |
| See the resource usage of the containers | `docker stats` |
| List the built images | `docker images` |

---

## Cleanup

| Action | Command |
|---|---|
| Remove project containers | `docker compose down` |
| Remove unused images, containers and networks | `docker system prune` |
| The above **including volumes** | `docker system prune --volumes` |

> `docker system prune` affects **all of Docker on your machine**, not just this project. Use it with judgment.

---

## Quick summary

```bash
# Start in DEVELOPMENT (background, with hot-reload)
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build

# Start in PRODUCTION (background)
docker compose up -d --build

# See live logs
docker compose logs -f

# Stop everything
docker compose down

# Apply changes to the SQL scripts after a `git pull` (DB reset, keeps Maven)
git pull
docker compose -f docker-compose.yml -f docker-compose.dev.yml rm -sf mysql
docker volume rm serviya_mysql_data
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build

# Apply a NEW backend dependency (pom.xml) in DEVELOPMENT
docker compose -f docker-compose.yml -f docker-compose.dev.yml restart backend

# Apply a NEW frontend dependency (package.json) in DEVELOPMENT (-V flag)
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build -V

# In PRODUCTION, a new dependency (backend or frontend) is applied by rebuilding
docker compose up -d --build backend   # or: ... --build frontend
```

### Frontend locally (only the UI, with the backend already running on :8080)

```bash
cd frontend/serviya
npm install       # only the 1st time or if package.json changed
npm run dev       # Vite with hot-reload on http://localhost:5173
npm run build     # compiles to dist/ (production)
npm run preview   # serves dist/ to test it
npm run lint      # ESLint over the whole project
```
