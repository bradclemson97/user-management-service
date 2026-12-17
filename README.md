# User Management Service

## 1. Overview
The **User Management Service** is a core microservice built with **Spring Boot 4.1.3**. It serves as the primary entry point for managing user identity, profile details, and coordinating access control across the application ecosystem.

This service is part of a distributed system and interacts directly with the following microservices:

* **Access Control Manager (ACM)**: Manages roles, permissions, and capabilities.
    > Repository: [https://github.com/bradclemson97/access-control-manager](https://github.com/bradclemson97/access-control-manager)
* **Keycloak Manager**: Handles identity provider integration and credential storage.
    > Repository: [https://github.com/bradclemson97/keycloak-manager](https://github.com/bradclemson97/keycloak-manager)

The service manages two distinct responsibilities:
1.  **Identity Orchestration**: Coordinating user creation between local storage, **Keycloak** (for authentication), and the **Access Control Manager** (for permissions).
2.  **Profile Management**: Maintaining detailed user information such as names and contact details.

## 2. Technical Stack
* **Java**: 17 (compiled for Java 17; the Docker image runs it on a Java 21 JRE)
* **Framework**: Spring Boot 4.1.3 (Spring Framework 7, Spring Security 7)
* **Database**: PostgreSQL 15, Hibernate 7 (managed by Spring Boot)
* **Migration**: Flyway
* **Communication**: Spring Cloud OpenFeign (Spring Cloud 2025.1)
* **Mapping**: MapStruct 1.6.3
* **JSON**: Jackson 3
* **API Docs**: springdoc OpenAPI (Swagger UI) 3.0.3
* **Identity provider**: Keycloak 26.8

## 3. Data Architecture
The service operates on the `user_management` schema, utilizing temporal tables for auditing and history tracking.

### Key Entities
* **User (`users`)**: Stores the `system_user_id` (UUID), which serves as the global unique identifier shared with Keycloak and ACM.
* **User Details (`user_details`)**: Stores profile information including `first_name`, `last_name`, and `primary_email`.
* **Temporal History**: Every table has a corresponding `_history` table (e.g., `users_history`) managed by a versioning trigger and the `sys_period` column.

## 4. Business Logic: User Creation Flow
The service implements a distributed transaction pattern (Saga-like) for creating users:

1.  **Local Persist**: The user is first saved to the `user_management` database within a `@Transactional` block.
2.  **Keycloak Integration**: The service calls the `keycloak-manager` client to create the identity and receive a temporary password.
3.  **ACM Integration**: The service calls the `access-control-manager` to initialize the user's permission record.
4.  **Error Handling (Compensation)**: If the ACM creation fails, a catch block triggers a rollback in Keycloak (`rollbackCreateUser`) to ensure the identity provider stays in sync with the application state.

## 5. Configuration & Environment
Configuration is primarily handled via `application.yml`.

### Key Properties
| Property | Description | Default Value |
| :--- | :--- | :--- |
| `SERVER_PORT` | Port for the service | `8080` |
| `DB_HOST` | PostgreSQL Database Host | `localhost` |
| `DB_PORT` | PostgreSQL Database Port | `5432` |
| `KEYCLOAK_MANAGER_URL` | Base URL for the Keycloak Manager | `http://localhost:8210` |
| `ACM_URL` | Base URL for the Access Control Manager | `http://localhost:8130` |
| `KEYCLOAK_ISSUER_URI` | Keycloak realm issuer URI for JWT validation | `http://localhost:9000/realms/system` |

## 6. Development & Build

This section and [Section 9](#9-manual-setup-steps) take you from a clean machine to a working local system. Allow about 30 minutes the first time.

### Prerequisites

| Tool | Version | Notes |
|---|---|---|
| JDK | 17 or later | e.g. `brew install openjdk@17` |
| Maven | — | Not needed: each Java repo includes the Maven wrapper (`./mvnw`) |
| Node.js | 24 LTS | For `user-management-ui` (e.g. `brew install node@24`) |
| Docker + Compose v2 | — | Docker Desktop, or Colima (below) |
| Git, OpenSSL | — | Preinstalled on macOS |

To use Docker without Docker Desktop:
```bash
brew install docker docker-compose docker-buildx colima
mkdir -p ~/.docker/cli-plugins
ln -sfn "$(brew --prefix)/opt/docker-compose/bin/docker-compose" ~/.docker/cli-plugins/docker-compose
ln -sfn "$(brew --prefix)/opt/docker-buildx/bin/docker-buildx" ~/.docker/cli-plugins/docker-buildx
colima start --cpu 4 --memory 6
```

> **Give the Docker VM at least 4 GB of memory.** Colima's default (2 GB) is not enough for PostgreSQL, Keycloak and keycloak-manager plus anything else you run in Docker: containers get killed with exit code 137. If Colima is already running, apply new limits with `colima stop && colima start --cpu 4 --memory 6`.

### 6.1 Clone the repositories

All five repositories must sit side by side in one folder: the Docker Compose files and the service builds refer to each other by relative path (`../keycloak-manager`, `../access-control-manager/security-library`).

```bash
mkdir -p ~/IdeaProjects && cd ~/IdeaProjects
for repo in user-management-infra user-management-service access-control-manager keycloak-manager user-management-ui; do
  git clone https://github.com/bradclemson97/$repo.git
done
```

### 6.2 Start the infrastructure

Run Docker Compose from the `user-management-infra` folder (not from a copy of the file elsewhere, because it builds `../keycloak-manager`):

```bash
cd ~/IdeaProjects/user-management-infra
docker compose up -d
```

This starts:
- **PostgreSQL 15** on `localhost:5432`: database `userdb`, credentials `postgres`/`password`
- **Keycloak 26.8** on `localhost:9000`: admin console credentials `admin`/`admin`
- **keycloak-manager** (`km`) on `localhost:8210`: built from `../keycloak-manager`

Wait until all three report `healthy` (the first run builds the keycloak-manager image, which takes a few minutes):

```bash
docker compose ps
```

> On this first start `docker logs km` shows `Failed to set up protocol mapper ... 404 Not Found`. That is expected: the `system` realm does not exist yet. You will restart `km` once Keycloak is configured in Section 9.

> **Local Keycloak keeps no data between containers.** It runs in development mode with an in-container database, so `docker compose down`, or anything that recreates the `keycloak` container, deletes the realm. Run `scripts/setup-local-keycloak.sh` again afterwards (Section 9). `docker compose stop`/`start` keeps the data.

### 6.3 Configure Keycloak

Follow [Section 9](#9-manual-setup-steps). The quickest route is the setup script in 9.0.

### 6.4 Build & run the Java services

`security-library` (inside the `access-control-manager` repository) is not published to a Maven repository, so install it into your local Maven repository first. Both ACM and UMS depend on it; repeat this whenever the library changes.

```bash
cd ~/IdeaProjects/access-control-manager/security-library
../mvnw install -DskipTests
```

Then start the services, each in its own terminal, **ACM first**:

```bash
# Terminal 1: Access Control Manager on :8130
cd ~/IdeaProjects/access-control-manager && ./mvnw spring-boot:run

# Terminal 2: User Management Service on :8080
cd ~/IdeaProjects/user-management-service && ./mvnw spring-boot:run
```

On first start each service runs its Flyway migrations, creating the `access_control` and `user_management` schemas in `userdb`, including the superuser's records.

Other useful commands:
* **Build and run the tests**: `./mvnw clean verify`
* **Stop a service running in the background**: `lsof -ti :8080 | xargs kill -9` (use `:8130` for ACM)

### 6.5 Start the UI

See [9.7](#97-configure-the-ui-environment) and [9.9](#99-start-the-ui), then log in as described in [10.0](#100-first-login-as-superuser).

### 6.6 Building the Docker image

The image build needs `security-library` from the `access-control-manager` repository, passed in as a named build context (this requires BuildKit, i.e. the `docker-buildx` plugin):

```bash
cd ~/IdeaProjects/user-management-service
docker build --build-context security-library=../access-control-manager/security-library -t user-management-service .
```

`docker compose -f docker-compose.prod.yml build` in `user-management-infra` passes the context automatically.

## 7. API Documentation
Detailed API endpoints and request/response models are available via Swagger UI once the service is running:
`http://localhost:8080/v1/docs`

## 8. Architecture Diagrams
User Management Entity Relationship
<img width="7155" height="4071" alt="User Manament ERD" src="https://github.com/user-attachments/assets/2dceb944-2f86-4616-b597-60feeb4660a7" />

User Creation Process Visualisation 
<img width="7175" height="4700" alt="User Creation Process Visualization" src="https://github.com/user-attachments/assets/3c19854d-bfff-41f6-b85e-6459ca095d5d" />

## 9. Manual Setup Steps

These steps configure Keycloak once after it is first started (and again whenever the local Keycloak container is recreated, see 6.2).

### 9.0 Quick path: setup script (local development)

From the infra repository, with the local Docker Compose stack running:

```bash
cd ~/IdeaProjects/user-management-infra
./scripts/setup-local-keycloak.sh
docker restart km
```

The script performs every Keycloak step in 9.1–9.6 and 9.8 with the local defaults (and is safe to re-run). At the end it prints:
- the `KEYCLOAK_CLIENT_SECRET` value to put in `user-management-ui/.env` (9.7)
- the temporary password for `superuser@system.local` (10.0)

After `docker restart km`, `docker logs km` should show `Created protocol mapper 'capabilities'` and `'systemRoles'` (or `already exists`). Then continue with [6.4](#64-build--run-the-java-services), [9.7](#97-configure-the-ui-environment) and [9.9](#99-start-the-ui).

The sections below describe the same configuration step by step: use them for production (with `https://app.bradleyclemson.com` instead of `http://localhost:3000`) or to understand what the script does.

### 9.1 Create the Keycloak realm and keep custom user attributes

1. Navigate to `http://localhost:9000` and sign in as `admin` / `admin`.
2. Click the realm dropdown (top-left) and select **Create realm**.
3. Set **Realm name** to `system` and click **Create**.
4. Go to **Realm settings** > **General** and set **Unmanaged attributes** to **Only administrators can write**. Save.

Step 4 matters. The application stores `systemUserId`, `capabilities` and `systemRoles` as Keycloak user attributes, and Keycloak 24+ silently discards attributes that are not declared in the realm's user profile. If this is left at **Disabled**, `systemUserId` never reaches the JWT and every API call returns 401. Do not choose **Enabled**: that lets users edit their own `capabilities` in the account console, and those values are copied into their access token.

### 9.2 Create the Keycloak manager service client

The `keycloak-manager` service calls the Keycloak Admin REST API using the OAuth2 client credentials grant.

1. Go to **Clients** > **Create client** and set **Client ID** to `system-manager-service`.
2. Set **Client authentication** to **On** (confidential). Disable **Standard flow** and **Direct access grants**; enable **Service accounts roles**.
3. Save, then on the **Credentials** tab set the **Client secret** to the value keycloak-manager uses:
   - **Local:** `gFdj5TMLFvvscCs5tVoFH6HrhjWrOAZE`. This development-only default is set in `user-management-infra/docker-compose.yml` and `keycloak-manager/src/main/resources/application.yml`.
   - **Production:** let Keycloak generate one and put it in `KEYCLOAK_MANAGER_SECRET` in `.env.prod`.
4. On the **Service accounts roles** tab, click **Assign role**, change the filter to **Filter by clients**, and assign these `realm-management` roles: **manage-users**, **manage-realm** and **manage-clients**. keycloak-manager needs **manage-clients** to create its protocol mappers; without it, startup logs `HTTP 403 Forbidden`.
5. On the **Client scopes** tab, click **Add client scope**, select **kc-admin-api** and add it as **Default**. Keycloak 26.8 rejects Admin REST API calls (HTTP 401) unless the token carries the admin API audience, which this scope adds.
6. Restart keycloak-manager (`docker restart km`) and check that `docker logs km` shows the `capabilities` and `systemRoles` protocol mappers being created, with no 401 or 403 errors.

### 9.3 Create the `system-users` group

All users created through the application are added to the `system-users` group, which must exist before the first user is created: go to **Groups** > **Create group**, name it `system-users`, and click **Create**.

### 9.4 Register the UI client

1. Go to **Clients** > **Create client** and set **Client ID** to `user-management-ui`.
2. Enable **Client authentication** (confidential client) and keep **Standard flow** enabled.
3. Set **Valid redirect URIs** to `http://localhost:3000/auth/callback`, **Valid post logout redirect URIs** to `http://localhost:3000`, and **Web origins** to `http://localhost:3000`.
4. Save, then copy the **Client secret** from the **Credentials** tab (you need it in 9.7).

> **Production:** replace every `http://localhost:3000` with `https://app.bradleyclemson.com`. The admin console is at `https://app.bradleyclemson.com/admin`.

### 9.5 Add the `systemUserId` protocol mapper to the UI client

The UI's tokens must carry `systemUserId` as a claim so UMS and ACM can identify the user.

1. Open the `user-management-ui` client > **Client scopes** tab > `user-management-ui-dedicated`.
2. Click **Add mapper** > **By configuration** > **User Attribute**, and fill in:

| Field | Value |
|---|---|
| Name | `systemUserId` |
| User Attribute | `systemUserId` |
| Token Claim Name | `systemUserId` |
| Claim JSON Type | `String` |
| Add to ID token / access token / userinfo | On |

3. Click **Save**.

> **`capabilities` and `systemRoles` mappers are created automatically** by keycloak-manager on startup (see 9.2 step 6). They embed the user's permissions in the JWT so services don't need a per-request call to ACM.

### 9.6 Bootstrap the superuser

The Flyway migrations create the superuser's records in UMS and ACM with the fixed ID `a0000000-0000-0000-0000-000000000001`, with every role assigned. Create the matching Keycloak account (via `kcadm.sh`, or the admin console as described below):

```bash
docker exec keycloak /opt/keycloak/bin/kcadm.sh config credentials \
  --server http://localhost:8080 --realm master --user admin --password admin

docker exec keycloak /opt/keycloak/bin/kcadm.sh create users -r system \
  -s username=superuser@system.local -s email=superuser@system.local \
  -s firstName=Super -s lastName=User -s enabled=true -s emailVerified=true \
  -s 'attributes.systemUserId=["a0000000-0000-0000-0000-000000000001"]'

docker exec keycloak /opt/keycloak/bin/kcadm.sh set-password -r system \
  --username superuser@system.local --new-password '<choose-a-temporary-password>' --temporary
```

In the admin console: **Users** > **Add user** (username and email `superuser@system.local`, first name `Super`, last name `User`), then on the **Attributes** tab add `systemUserId` = `a0000000-0000-0000-0000-000000000001`, and on the **Credentials** tab set a temporary password.

Check the attribute was kept. If it is missing, revisit 9.1 step 4:

```bash
docker exec keycloak /opt/keycloak/bin/kcadm.sh get users -r system -q username=superuser@system.local | grep -A1 systemUserId
```

> **Production:** run the same commands on the server, using the Keycloak admin credentials from `.env.prod`. keycloak-manager's own API can't be used for this, because it requires a Bearer token from an existing user.

### 9.7 Configure the UI environment

```bash
cd ~/IdeaProjects/user-management-ui
cp .env.example .env
```

Then set at least these two values in `.env` (the others default to the local URLs and ports):

```
SESSION_SECRET=<generate with: openssl rand -base64 32>
KEYCLOAK_CLIENT_SECRET=<the user-management-ui client secret from 9.4, or printed by the 9.0 script>
```

### 9.8 Set the Keycloak login theme

1. In **Realm settings** > **Themes**, set **Login theme** to **gov-uk**. Save.
2. In **Realm settings** > **Login**, enable **Email as username**.

The `gov-uk` theme is mounted into the Keycloak container from `user-management-infra/keycloak-theme`.

### 9.9 Start the UI

```bash
cd ~/IdeaProjects/user-management-ui
npm install
npm run dev       # development (hot-reload)
# or
npm run build && npm start   # production mode
```

The UI is available at `http://localhost:3000`. It needs Keycloak running and reachable at `KEYCLOAK_BASE_URL` when it starts: if it exits with `ECONNREFUSED ... 9000`, check `docker compose ps`.

### 10.0 First login as superuser

1. Open `http://localhost:3000`. You are redirected to the GOV.UK-styled Keycloak sign-in page.
2. Sign in as `superuser@system.local` with the temporary password from 9.6 (or printed by the 9.0 script).
3. Keycloak asks you to create a permanent password.
4. You are redirected back to the **Users** list.

The superuser has every role and capability via the ACM bootstrap migration, so you can now create users (**Create user**) and assign roles. As a check that everything is wired up, create a test user: it should appear in the list, and in Keycloak under **Users** with a `systemUserId` attribute.

To log out: `http://localhost:3000/auth/logout`

## 11. Troubleshooting (local development)

| Symptom | Cause and fix |
|---|---|
| A container exits with code `137` | The Docker VM ran out of memory. Give it at least 4 GB (`colima stop && colima start --cpu 4 --memory 6`). |
| `docker logs km`: `protocol mapper ... 404 Not Found` | The `system` realm doesn't exist yet: do Section 9, then `docker restart km`. |
| `docker logs km`: `401 Unauthorized` | The `system-manager-service` secret doesn't match keycloak-manager's (9.2 step 3), or the `kc-admin-api` scope is missing (9.2 step 5). |
| `docker logs km`: `403 Forbidden` | The service account is missing **manage-clients** (9.2 step 4). |
| Logged in, but every page returns 401/403 | The token has no `systemUserId` claim: check the 9.5 mapper, and that the user still has the attribute (9.1 step 4, 9.6). |
| The realm disappeared | The local Keycloak container was recreated (6.2): re-run `scripts/setup-local-keycloak.sh` and `docker restart km`. |
| UMS build: `Could not find artifact com.example:security-library` | Install the library first (6.4). |
| `docker build` fails at `COPY --from=security-library` | Pass the build context (6.6) and make sure `docker buildx version` works. |
| `docker logs km` shows `No two words should be the same` | Harmless: the password generator retrying, logged at ERROR level. |
