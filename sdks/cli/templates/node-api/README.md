# Node API starter
Requires an API key with scopes `cache:read,cache:write,errors:write`:
`infralio keys create starter --scopes cache:read,cache:write,errors:write`
Then `npm install && INFRALIO_API_KEY=nxk_... npm start`. The counter is not atomic (read-then-write); use the database for exact counts.
