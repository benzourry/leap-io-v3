# LEAP-IO v3 - Backend for LEAP App Builder

LEAP-IO v3 is the backend service powering the LEAP App Builder. It provides robust APIs and backend logic for building, managing, and deploying applications via the LEAP platform.

## Table of Contents

- [Features](#features)
- [Getting Started](#getting-started)
- [Usage](#usage)
- [API Reference](#api-reference)
- [Contributing](#contributing)
- [License](#license)
- [Contact](#contact)

## Features

- Scalable Java-based backend
- RESTful API endpoints
- User authentication and authorization
- Data management and persistence
- Integration with LEAP frontend
- Extensible architecture for future modules

# About LEAP App Builder

**LEAP App Builder** is a web-based application development platform designed to streamline the creation of modern web apps. It is powered by three core components:

- **LEAP-IO** – The backend engine that powers data processing and API services  
- **LEAP-DESIGN** – A no-code editor for designing app logic and UI  
- **LEAP-RUN** – The runtime engine that executes and renders the app in real time

LEAP App Builder adopts a **building block** and **metadata-driven** approach, allowing apps to be constructed from reusable components. By leveraging a technology-agnostic metadata format, applications built with LEAP remain compatible and up-to-date with the evolving LEAP runtime — without requiring manual intervention from developers.

## Available Instances
<img width="240" height="356" alt="LEAP-based Platform" src="https://github.com/user-attachments/assets/9069bf7e-a24e-45d2-b16e-e780baab4f65" />

As of now, there are **six active instances** of the LEAP App Builder platform:


1. **LEAPMY** – Public and community instance  
2. **IA** – Privately managed by UNIMAS  
3. **AA** – Privately managed by UNIMAS  
4. **IREKA** – Commercial installation by UNIMAS  
5. **AppWizard** – Privately managed by Sarawak Skills  
6. **KBORNEO** – Privately managed by ICATS University College


## Getting Started

### Prerequisites

- Java 17 or later
- Maven 3.6.3 or later
- Tomcat 11 (Servlet 6.1) for WAR deployments
- GraalVM 25 for native-image builds
- Database (e.g., PostgreSQL, MySQL)
- Clone this repository

When using external configuration with the Jackson 2 compatibility module, use the `spring.jackson2.*` prefix for Jackson 2 settings. After changing these settings, rebuild the application and redeploy the WAR; also update any external configuration or environment variables that still use the old prefix.

JSON API responses serialize `java.util.Date` values as Unix epoch milliseconds, including responses using `@JsonResponse` mixins.

Browser authentication uses separate `leap_designer_auth` and `leap_runtime_auth` HttpOnly cookies. The designer sends `X-Client-Context: designer`, including for Run As previews; the standalone runtime sends `X-Client-Context: runtime`. OAuth authorization navigations use `client_context` to preserve the same choice through the callback. Requests without a context continue to use the legacy `leap_auth` cookie for older clients; scoped requests never fall back to it. Existing browser sessions must sign in again after upgrading the frontends. Deploy the backend before the updated frontends.

Configure `app.oauth2.authorized-redirect-uris` with the frontend callback URLs for every deployed frontend; their origins are also used to restrict credentialed CORS and browser state-changing requests. Production deployments must terminate HTTPS correctly so the auth cookie is marked `Secure`.

JWTs use `app.auth.token-expiration-msec`; when unset or non-positive, the backend defaults to 24 hours. The authentication cookie expires with the JWT.

Logout revokes the valid JWTs presented in the selected auth cookie, bearer header, and `token` parameter. Copies of those tokens can no longer authenticate or restore a session; independently issued tokens and API keys are not revoked. Logout in one context does not revoke the other context's independently issued token. Older JWTs are supported, although identical JWTs issued before this update cannot be distinguished. Newly issued JWTs have unique IDs. Requests already authenticated before logout may still finish.

After logout, the next OAuth sign-in using UNIMAS ID, i-CATS ID, MyDigitalID, ssOne, or Microsoft Azure AD requests `prompt=login`. The identity provider controls the actual authentication experience; this does not end its session or sign the user out of other applications. Other providers, including Google and custom providers, retain their existing behavior and may sign in without re-authentication. The request is tracked by a context-specific HttpOnly browser cookie (up to 10 years), cleared only after a successful prompted OAuth sign-in; clearing or blocking cookies prevents this behavior. Clearing a runtime session while switching local test apps also triggers it.

Revocation uses a shared database table and requires MariaDB/MySQL-compatible `ON DUPLICATE KEY UPDATE` support. All backend instances must use the same database and run this version; older instances will not enforce revocation. Deploy the schema before routing traffic to the new version. Hibernate creates the table when schema updates are enabled. Otherwise, apply the following migration:

```sql
CREATE TABLE revoked_auth_token (
    token_hash VARCHAR(64) NOT NULL PRIMARY KEY,
    expires_at BIGINT NOT NULL,
    INDEX idx_revoked_auth_token_expiry (expires_at)
);
```

Only SHA-256 token hashes are stored. Expired records are removed hourly; tokens without an expiry remain recorded. JWT validation now requires database access, and logout fails without clearing the auth cookie if revocation cannot be committed. Monitor database availability and cleanup failures.

OAuth authorization requests are kept in the server-side HTTP session, valid for fifteen minutes, and consumed once. Expired requests are removed on the next OAuth request or when the session expires. The browser must send the session cookie on the provider callback; configure its `Secure` and `SameSite` settings for the deployment and callback method. Multi-instance deployments require sticky sessions for OAuth initiation and callback: the consumption lock is local to each backend instance, so shared session storage alone does not ensure atomic consumption across instances. In-flight OAuth logins started before deployment must be restarted.

Failed authorizations redirect to the calling frontend with a plain `error` code added to the callback URL (for example `https://frontend.example/?error=authorization_request_not_found#/`), encoded as a single query parameter so the request remains a valid HTTP target. The code is `OAuth2Error#getErrorCode()`, never an exception message. When the originating redirect URI is missing, expired, or not matched by `app.oauth2.authorized-redirect-uris`, the redirect falls back to `app.oauth2.failure-redirect-uri` (default `/`); frontends read the code once, display it, and remove it from the address bar.

### Setup

```bash
git clone https://github.com/benzourry/leap-io-v3.git
cd leap-io-v3
# Configure environment variables and database connection
# Build the project
mvn clean install
# Run the application
mvn spring-boot:run
