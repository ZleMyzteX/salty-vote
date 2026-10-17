# salty-vote → saltybots stack onboarding

Goal: get `vote.saltybots.com` running on the existing server **without recreating any other container** (postgres, pgbouncer, authelia, traefik, casino, ...).

## What's already done (verified in `saltybots-deploy`)

| Piece | State |
|---|---|
| `docker-compose.yml` → `salty-vote` service | present, `profiles: [vote]`, Traefik + Authelia labels, `jdbc:postgresql://pgbouncer:5432/vote` as `vote_user` |
| `docker-compose.yml` → postgres env `VOTE_DB_PASSWORD` | present |
| `.env.example` → `VOTE_DB_PASSWORD` | present |
| `postgres/init/01_init.sh` → `vote_user`, `vote` DB, `citext` | present, **but never runs on the live server** (see below) |
| `pgbouncer/pgbouncer.ini` → `vote` (session mode, needed for Flyway/jOOQ) | present locally |
| `pgbouncer/userlist.txt` → `vote_user` | **missing** (`TODO` on the last line) |
| `authelia/configuration.yml` | **no change needed**: `*.saltybots.com` falls under `default_policy: one_factor`, and `/actuator/health` is already bypassed |
| DNS | **no change needed**: `*.saltybots.com` A record exists. The TLS cert is issued by Traefik on first request |
| App side | `RemoteUserAuthFilter` reads `Remote-User/Groups/Email`; `admins` group → admin; `application-prod.properties` reads `SPRING_DATASOURCE_*`; the Dockerfile bakes in `SPRING_PROFILES_ACTIVE=prod` and the health check hits `/actuator/health` |

**"Profile on the machine"** = the compose profile `vote`. It is already declared. A profile service starts when you name it explicitly (`docker compose --profile vote up -d --no-deps salty-vote`), so nothing extra needs setting on the server.

## Why the DB needs manual steps

`/docker-entrypoint-initdb.d/01_init.sh` only runs when the Postgres data volume is empty. The volume already exists, so the `vote` role and database must be created by hand. PgBouncer also only knows roles listed in `userlist.txt`, and it reloads on SIGHUP, so no restart is needed.

## What NOT to run

`make deploy-all`, `make up`, `make recreate-compose`, and `make deploy` / `make vote-up` (they pass `--remove-orphans`).
- Adding `VOTE_DB_PASSWORD` to `.env` changes the postgres container's env. The next plain `up -d` would **recreate postgres**. That keeps the data but causes downtime for every DB-backed app and Authelia.
- `--remove-orphans` deletes any running container that the local compose file doesn't define. For example, `build-all-sync` still builds math-quest, but the compose file has no mathquest service.

Use the targeted commands below instead.

## Steps

Run from `saltybots-deploy/`.

```bash
cd ~/gitproj/saltybots/saltybots-deploy
export SRV=root@46.225.165.93 DIR=/opt/property-poc
```

### 0. Pre-flight (read-only)

```bash
make ps                # note what's running; every service should be defined in docker-compose.yml
make backup-db         # pg_dumpall → backups/
ssh $SRV "cat $DIR/.env" | diff - .env    # server .env vs local .env
```

The diff should show only `VOTE_DB_PASSWORD` (and nothing the server has that your local `.env` lacks). If the server's `.env` already has a `VOTE_DB_PASSWORD`, reuse that value. Don't generate a new one.

### 1. Secret

```bash
openssl rand -hex 24   # put this in the local .env as VOTE_DB_PASSWORD=...
```

Use hex so there are no special characters in the SQL, `.env` or JDBC.

### 2. Upload compose + .env only (nothing is recreated by a copy)

```bash
scp docker-compose.yml .env $SRV:$DIR/
```

### 3. Create the role and database in the running Postgres

Same content as `01_init.sh`. The password is read from the server's `.env`.

```bash
ssh $SRV 'cd /opt/property-poc && PW=$(grep "^VOTE_DB_PASSWORD=" .env | cut -d= -f2-) && docker exec -i postgres psql -U postgres -v ON_ERROR_STOP=1 -v pw="$PW"' <<'SQL'
CREATE USER vote_user WITH PASSWORD :'pw';
CREATE DATABASE vote OWNER vote_user;
REVOKE ALL ON DATABASE vote FROM PUBLIC;
\c vote
CREATE EXTENSION IF NOT EXISTS citext;
SQL
```

If it fails with "role already exists", something was created earlier. Inspect it before continuing (`\du`, `\l`).

### 4. Get the SCRAM hash and add it to PgBouncer

```bash
ssh $SRV 'docker exec -i postgres psql -U postgres -At' <<'SQL'
select format('"%s" "%s"', rolname, rolpassword) from pg_authid where rolname = 'vote_user';
SQL
```

Paste the output line into `pgbouncer/userlist.txt`, replacing the `; TODO: Add vote_user ...` line. Make sure the file ends with a newline. Then:

```bash
scp pgbouncer/pgbouncer.ini pgbouncer/userlist.txt $SRV:$DIR/pgbouncer/
ssh $SRV 'docker kill -s HUP pgbouncer'     # reload config + userlist, no restart, connections stay up
```

scp rewrites the files in place, so the bind mount sees them. If step 5 fails with an auth error, run `docker restart pgbouncer` (a brief blip for all apps, still not a recreate).

### 5. Verify the DB path through PgBouncer (throwaway container)

```bash
ssh $SRV 'cd /opt/property-poc && PW=$(grep "^VOTE_DB_PASSWORD=" .env | cut -d= -f2-) && docker run --rm --network proxy -e PGPASSWORD="$PW" postgres:17-alpine psql -h pgbouncer -U vote_user -d vote -c "select current_user" -c "\dx"'
```

Expect `vote_user` and `citext` in the list. Don't continue until this works.

### 6. Build + ship the image

```bash
(cd ../salty-vote && make build)    # linux/amd64, SPRING_PROFILES_ACTIVE=prod
make sync IMAGE=salty-vote          # docker save | ssh docker load
```

This builds from the current working tree, which has a lot of uncommitted changes (JWT removal, Authelia switch). Commit first if you want the deployed image to match a commit.

### 7. Start only salty-vote

```bash
ssh $SRV 'cd /opt/property-poc && docker compose --profile vote up -d --no-deps salty-vote && docker compose ps salty-vote'
```

`--no-deps` means pgbouncer and postgres are untouched. There is deliberately no `--remove-orphans`.

### 8. Verify

```bash
ssh $SRV 'docker logs -f --tail=100 salty-vote'    # look for Flyway "Successfully applied N migrations" and "Started SaltyVoteApplication"
make ps                                             # everything else should show the same uptime as before
```

Then:
- Open `https://vote.saltybots.com`. The first hit may take about 30s while Let's Encrypt issues the cert. You'll be sent to Authelia, then back.
- Your Authelia user (`authelia/users_database.yml`, hot-reloaded) needs an `email` and, for admin rights, the `admins` group. The first `/api/*` call upserts the user into `vote.users`.
- `https://vote.saltybots.com/actuator/health` should answer without a login.

## Later updates

```bash
(cd ../salty-vote && make build) && make sync IMAGE=salty-vote
ssh $SRV 'cd /opt/property-poc && docker compose --profile vote up -d --no-deps salty-vote'
```

`make vote-down` stops and removes it. `make vote-up` starts it, but it passes `--remove-orphans`. Once step 0 shows the compose file matches what is running, that is fine.

## Heads-ups (not blockers)

- **`JAVA_OPTS` in compose replaces the Dockerfile's `JAVA_OPTS`**, so `-Duser.timezone=UTC` is lost (the casino service has the same pattern). If vote deadlines are time-sensitive, add it to the compose `JAVA_OPTS` for `salty-vote`.
- **Scraping:** the app depends on Selenium, but the runtime image is `eclipse-temurin:21-jre-alpine` with no browser. Selenium-based Airbnb scraping will fail in the container. jsoup-based scraping is fine. Check which path the "external data" feature uses.
- **Memory:** salty-vote adds a second 448m-heap JVM next to casino. Check `make status` before and after.
- **Access policy:** any Authelia user can reach vote (default `one_factor`). To restrict it to a group, add a rule for `vote.saltybots.com` in `authelia/configuration.yml`. That file isn't bind-mounted as watched, so it needs `make restart SERVICE=authelia`.
- **Local dev** is unaffected: `make dev` here starts only a local Postgres, and the app uses `auth.dev-mode`. It isn't wired into `dev-auth/nginx.conf`, and it doesn't need to be.

## Rollback

```bash
make vote-down
ssh $SRV 'docker exec -i postgres psql -U postgres' <<'SQL'
DROP DATABASE vote;
DROP USER vote_user;
SQL
```

Then remove the `vote_user` line from `userlist.txt` and send SIGHUP to pgbouncer again.
