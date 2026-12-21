# Local credentials and authorization

Phase 4A is a local simulated API, not a public banking service. The migration owner provisions each operator or demo user out of band; there is no public registration, password login, anonymous funding, default credential, or credential-reset endpoint. Use the default loopback bind. Remote deployment requires TLS, restricted database identity, secure credential distribution, request/rate limits and a separate release review.

## Provision an identity

Start LedgerCore once so Flyway V6 exists. On your own Windows PowerShell session generate 32 random bytes, encode them as lowercase hex, and hash the **ASCII token string** (not the decoded bytes). Keep the token private. Run the printed SQL in the dedicated LedgerCore database as the migration owner (not runtime). Choose USER or ADMIN before generating; create separate identities for the two roles.

```powershell
$role = 'USER' # or ADMIN
$id = [guid]::NewGuid()
$random = New-Object byte[] 32
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($random)
$rng.Dispose()
$token = -join ($random | ForEach-Object { $_.ToString('x2') })
$sha = [System.Security.Cryptography.SHA256]::Create()
$hash = -join ($sha.ComputeHash([Text.Encoding]::ASCII.GetBytes($token)) | ForEach-Object { $_.ToString('x2') })
$sha.Dispose()
"INSERT INTO api_principal(id,role,token_hash) VALUES ('$id','$role',decode('$hash','hex'));"
```

The SQL contains a digest only. Keep the token in the current shell variable or a secure secret store. Never paste it into Git, a chat, screenshots, query strings or shared logs. Use `$headers = @{Authorization = "Bearer $token"}` with PowerShell `Invoke-RestMethod`; do not put the raw token in a command-line argument. Example for USER (after applying the printed SQL):

```powershell
$base = 'http://127.0.0.1:8080/api/v1'
$account = Invoke-RestMethod -Method Post -Uri "$base/accounts" -Headers $headers
Invoke-RestMethod -Uri "$base/accounts/$($account.accountId)" -Headers $headers
```

See [API.md](API.md) for admin funding and user transfer request shapes. Save the USER account ID, not the token, for the administrator's funding request. Account IDs are not secrets or proof of ownership. The recipient account ID may belong to another user, by design. Transfer does not provide a recipient owner lookup or balance read.

## Browser dashboard

The [local dashboard](DASHBOARD.md) sends the same bearer header, with no browser storage or session cookies. GET /api/v1/session returns the current identity and role only. Disconnect clears tab memory, not server credentials, and cannot undo dispatched transactions. Keep the loopback binding; do not share tokens.

## Credential lifecycle

- V6 stores principal UUID, role, unique 32-byte digest and enabled flag. Runtime can SELECT but cannot provision or alter principals. The high-entropy token is a bearer secret, not a human password. Never reuse a principal UUID for a different person or role; the UUID is the durable ownership and idempotency namespace.
- Disable via owner SQL `UPDATE api_principal SET enabled=false WHERE id='<principal uuid>';`. For rotation generate another random token and replace only token_hash for the same UUID, then enable if intended. Authentication queries the current DB state every request; a request already authorized may finish after revocation.
- Bearer header only, no HTTP Basic, cookie/session auth or query token. CSRF protection is disabled for this header-only API; no CORS policy granting cross-origin access. Revisit both if browser credential mechanisms are introduced.
- Explicit method/route allowlist, USER/ADMIN disjoint. Source-account ownership is checked before a keyed transfer including replay; account ownership is immutable in V2. Participants may inspect a posted transaction and both postings, but no foreign balances, owner identifiers or actor metadata in transaction history. The transfer recipient identifier can be validated by attempted transfers; this API does not promise recipient existence confidentiality.
- API-layer authorization is not PostgreSQL row-level security. The runtime DB role has ledger-wide read/write protocol access; compromise of that credential or the migration owner bypasses the HTTP policy.
- No rate limiting, automated credential expiry, per-user quotas, payload-size gate, credential-management UI, or tamper-proof operator audit yet. Keep this local. UUID-ordered pages are bounded but not a stable snapshot across requests.

Security design references: [OWASP API object authorization](https://api-security.owasp.org/editions/2023/en/0xa1-broken-object-level-authorization/) and [OWASP REST assessment](https://cheatsheetseries.owasp.org/cheatsheets/REST_Assessment_Cheat_Sheet).
