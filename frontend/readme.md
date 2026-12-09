# Fair Share Frontend

The frontend is built with React and Vite. It provides account authentication,
household management, expense splitting, payment requests, and monthly spending summaries.

## Getting started

Use Node.js 22 (22.12 or newer) and npm. Run the following commands from the frontend directory:

```sh
npm ci
cp .env.example .env
```

Fill in the four `VITE_FIREBASE_*` values in `.env` with your Firebase web app
configuration. Start the backend on port 8080, then run:

```sh
npm run dev
```

Open http://127.0.0.1:5173 in your browser. See the
[main README](../readme.md#install-guide) for backend and Firestore setup.

## Testing and building

- `npm test` — run all frontend unit tests.
- `npm run test:watch` — run tests in watch mode.
- `npm run build` — build the frontend for production.

See the [browser testing guide](e2e/README.md) for end-to-end tests.
