# CloudNode access model

This document is the implementation contract for Android and the CloudNode API.
It does not authorize changes to the production API, Marzban, or the Telegram bot.

## Access types

### 1. Administrator-provisioned CloudNode user

- An administrator manually creates the user in the CloudNode Marzban instance.
- The administrator sends that user's connection/subscription link to a client.
- The user is permanent in Marzban. Expiration of an advertising package, traffic exhaustion, VPN disconnect, app restart, or a failed connection MUST NOT delete or recreate this user.
- The Android app imports the link using the dedicated "Добавить ссылку из буфера обмена" action.
- The app sends the link to the CloudNode API. The API must verify it against users/configurations in the configured CloudNode Marzban instance. Do not trust a client-provided username, server address, or arbitrary VLESS URI.
- On successful validation, the API binds the existing Marzban username/user ID to the authenticated device. The original username and connection identity/link must remain stable.
- Each successfully rewarded ad grants one 60-minute access window and 5 GiB of traffic for this existing user.
- When a package ends, Android disconnects the VPN. The Marzban user remains present and the app offers another rewarded ad.
- On the next confirmed reward, the API renews the same user's access window and traffic allowance. It must correctly reset or account for Marzban usage counters so the client receives a fresh 5 GiB allowance. It must not accidentally add 5 GiB to an old counter or reset a different user's usage.
- Only an explicit client action "Отказаться от доступа по ссылке", followed by server-side confirmation, may unbind the device and delete this administrator-provisioned user from Marzban. The app then returns to standard CloudNode access.

### 2. Standard advertising access

- The API creates a separate temporary user for the normal rewarded-ad package.
- One confirmed reward grants 30 minutes and 250 MB.
- These standard advertising-created temporary Marzban users are deleted by the API when either limit is reached (30 minutes OR 250 MB), and also when the user manually disconnects the VPN.
- Deletion removes only the temporary Marzban user. The permanent device-to-username archive mapping in the API database must remain, so the next rewarded access recreates the same Marzban username.
- The Android client must call the authenticated session-stop route on manual disconnect and when the API reports that the grant has expired or its traffic quota is exhausted. The local VPN tunnel must still stop if the API is temporarily unreachable.
- The API's session-stop operation must be idempotent and must delete only a standard advertising-created temporary user. It must never delete administrator-provisioned users, Premium users, or unrelated Marzban accounts.
- These users are not administrator-provisioned users and must never be confused with them.

### 3. Premium

- Premium is a separate paid entitlement managed by the existing Telegram bot/payment flow.
- Android must open the Telegram bot for purchase/management. A rewarded ad must not be treated as payment or as Premium activation.
- Do not change bot payment or tariff logic as part of the Android admin-link work.

### 4. External profiles

A link that does not belong to a user/configuration in the configured CloudNode Marzban instance is not an administrator CloudNode link. The API must reject it for the administrator-access flow. Do not attempt to delete, modify, reset, or administer accounts on third-party servers.

## Clipboard import UX

Add a clearly visible home-screen action: **Добавить ссылку из буфера обмена**.

1. Read clipboard text only after the user taps the button.
2. If the clipboard is empty, show a clear message.
3. Validate basic URI/format locally for helpful feedback, but treat local parsing as syntax validation only.
4. Show a confirmation preview without exposing the full secret link in logs or analytics.
5. Submit every supported VLESS/VMess/Trojan/subscription link over HTTPS to the authenticated CloudNode API, regardless of hostname. Hostname is not proof of ownership: an administrator-provisioned CloudNode user's link may use a non-cloudnodes.ru host.
6. The API extracts the account identity from the link and checks for an exact match against users/configurations in the configured CloudNode Marzban instance. On a match, it binds the exact user and returns a stable account identifier plus canonical profile data. If there is no match, it returns HTTP 404 without side effects; Android then stores the link as external. Authentication, network, and server errors must never be treated as external.
7. Persist the admin access type and binding on the device only after server validation succeeds.
8. Import/update the corresponding local VPN profile without clearing unrelated profiles or groups.
9. On app restart, restore the bound profile/status from the API.
10. Add an explicit **Отказаться от доступа по ссылке** action. Require confirmation. Call a dedicated API operation; remove the local binding/profile only after the API confirms success. The API deletes only the exact bound administrator-created Marzban user, never a standard or unrelated user.

## Required API behavior (contract; endpoint names are not prescribed here)

- Authenticated device registration and authorization.
- Validate a pasted connection/subscription link against the CloudNode Marzban instance.
- Bind the validated Marzban user to the device and return a stable user identifier.
- Read admin-link access status and package expiry/remaining traffic.
- Grant/renew an admin-link package only after the Yandex rewarded SDK reports `onRewarded`.
- Preserve the Marzban username and connection identity while updating access expiry and a fresh 5 GiB allowance.
- Reset/account traffic counters safely and atomically, with idempotency protection against duplicate reward callbacks/retries.
- Expire the 60-minute app entitlement and cause Android to disconnect without deleting the admin user.
- Explicitly revoke the admin-link binding and delete only that linked Marzban user after client confirmation.
- Keep the standard 30-minute/250-MB temporary-user lifecycle separate.
- Never accept an arbitrary VLESS link as proof of ownership. Never trust a user-supplied Marzban username.

## Android/API route contract used by the current client implementation

The Android client uses these authenticated routes for the administrator-linked mode:

- Android sends every supported pasted link to `POST /api/v1/admin-link/import` with JSON `{"link":"<clipboard value>"}`, regardless of hostname. The API must extract the account identity and validate an exact match against the configured CloudNode Marzban instance. On match, bind the exact existing user and return `{"profile_link":"<canonical profile>","username":"<marzban username>"}`. If there is no exact match, return HTTP 404 without side effects; Android then stores the link as external. Do not classify by hostname, and do not treat network/auth/server errors as external links. Reject arbitrary or unverifiable VLESS accounts.
- `GET /api/v1/admin-link/status` returns `available`, `remaining_seconds`, `traffic_limit_bytes`, and `traffic_used_bytes`.
- `POST /api/v1/admin-link/reward` is called only from the Yandex SDK `onRewarded` callback. It renews the already-bound Marzban user for 3600 seconds and a fresh 5 GB allowance. The username and profile identity remain unchanged. Usage-counter reset must target only the bound user and be safe against duplicate requests.
- After a successful admin reward, the client uses the existing `POST /api/v1/session/start`, `GET /api/v1/vpn/profile`, `GET /api/v1/session/status`, and `POST /api/v1/session/stop` session routes.
- `POST /api/v1/admin-link/revoke` is called only after the user confirms **Отказаться от доступа по ссылке**. It deletes only the exact Marzban user bound to that device and clears that binding. The Android app removes the corresponding local profile only after API success.

Standard advertising access continues to use `POST /api/v1/access/reward` and `GET /api/v1/access/status`, with 30 minutes / 250 MB. It must never call the admin-link reward or revoke routes.

These route names and response fields are now the Android client's expected contract. They still need to be implemented and tested in the isolated API on port 8082 before the new admin-link UI can be considered end-to-end complete. No production API or Marzban changes are authorized by this document.

## Safety and rollout boundaries

- Do not alter the Telegram bot, its tariffs, payment logic, or bot database.
- Do not alter production API port 8081, production Marzban, Xray, Docker, or running services during Android implementation.
- Implement and test the API contract in the isolated test environment first (the existing test API on port 8082).
- Do not enable the Android admin-link flow against production until the test API and full lifecycle tests pass.
- Do not log raw connection links, device tokens, or other credentials.
