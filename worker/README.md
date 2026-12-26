# Deploy your own sync Worker

BackLog syncs through a small Cloudflare Worker with a D1 database, in your own account. It only ever stores encrypted values. You deploy it once, from a terminal.

You need a free [Cloudflare account](https://dash.cloudflare.com/sign-up), Node 22 or later, and BackLog on your Mac.

## Deploy

1. Get the code and sign in:
   ```sh
   git clone https://github.com/Arkadipta/BackLog.git
   cd BackLog/worker
   npm ci
   npx wrangler login
   ```
2. Create the database:
   ```sh
   npx wrangler d1 create backlog
   ```
   If it offers to edit your configuration, say no. Copy the `database_id` it prints into `wrangler.jsonc`, **in place of the one there**, which belongs to my account and won't work in yours.
3. Create the tables, then deploy:
   ```sh
   npx wrangler d1 migrations apply backlog --remote
   npx wrangler deploy
   ```
   The last line shows the Worker's address, such as `https://backlog-sync.<you>.workers.dev`.
4. On the Mac, open BackLog's Settings › Sync, and next to "Sync with your Cloudflare Worker" click **Set Up…**. It shows a token. Give it to the Worker, pasting it when asked:
   ```sh
   npx wrangler secret put AUTH_TOKEN
   ```
5. Back in BackLog, enter the Worker's address and click **Test**, then **Start Syncing**.

To add your phone, click **Show Code** on the Mac and scan it from Settings › Sync with your Mac on the phone.

## Update

Pull the new code, keep your own `database_id`, and run `npm ci` and step 3 again. Migrations that have already run are skipped.

## Use it day to day

- **Limits:** a week of daily use on a Mac and a phone peaked at 0.7% of the free tier's daily writes and 0.1% of its reads.
- **If a device is lost or stolen:** it has your secret, so start again with a new one. What's on the Worker is sealed with the old secret, so it needs an empty database too:
  1. On each device you still have, unpair in Settings › Sync. Your tasks stay on it.
  2. Run `npx wrangler d1 delete backlog`.
  3. Do steps 2 to 5 above again. The Mac makes a new secret and sends all its tasks. Then pair your other devices.

## Run it locally

```sh
printf 'AUTH_TOKEN=dev-token\nDEV_MODE=1\n' > .dev.vars
npx wrangler d1 migrations apply backlog --local
npx wrangler dev
```

`npm test` runs the tests. `DEV_MODE=1` is for local use only: never set it on a deployed Worker. [API.md](API.md) describes every request.
