# Deploying to GCP with GitHub Actions

The app deploys as **one Cloud Run service**: the Docker image builds the React frontend and serves it from Spring Boot alongside the API. Data lives in **Firestore** and sign-in uses **Firebase Auth**, in the same GCP/Firebase project.

```text
push to main ──► "Build and test" (ci.yml) ──passes──► "Deploy to Cloud Run" (deploy.yml)
                                                        1. sign in to GCP via Workload Identity (no keys)
                                                        2. docker build + push to Artifact Registry
                                                        3. firebase deploy firestore rules + indexes
                                                        4. gcloud run deploy
                                                        5. GET /api/health must report UP
```

Deploys happen only for commits on `main` that pass every CI job. You can also start one by hand from **Actions → Deploy to Cloud Run → Run workflow**.

## One-time setup

You need `gcloud` (`brew install --cask google-cloud-sdk`) and to be an Owner of the Firebase project.

### 1. Prepare the project

Use your existing Firebase project as the GCP project, since Auth already lives there.

1. In the [Firebase console](https://console.firebase.google.com), switch the project to the **Blaze (pay as you go)** plan. Cloud Run requires billing. At class-project traffic it stays within the free tier. Setting a budget alert under *Billing → Budgets* is a good idea.
2. Sign in to gcloud:
   ```sh
   gcloud auth login
   ```

### 2. Run the setup script

```sh
PROJECT_ID=<your-firebase-project-id> ./scripts/gcp-setup.sh
```

You can override `REGION` (default `us-east1`), `SERVICE` and `REPOSITORY` the same way. The script is safe to re-run. It:

- enables the needed APIs
- creates the Firestore database if there isn't one. **Its location is permanent.**
- creates an Artifact Registry Docker repository
- creates two service accounts:
  - **`github-deployer`** can push images, deploy Cloud Run and publish Firestore rules and indexes.
  - **`roommate-expenses-runtime`** is what the app runs as. It can only read and write Firestore.
- sets up **Workload Identity Federation**, so GitHub Actions in *this repository only* can act as the deployer without a downloaded key file.

At the end it prints the values for the next step.

### 3. Add GitHub repository variables

Go to **Settings → Secrets and variables → Actions → Variables** and add:

| Variable | Value |
|---|---|
| `GCP_PROJECT_ID`, `GCP_REGION`, `CLOUD_RUN_SERVICE`, `ARTIFACT_REPOSITORY` | printed by the script |
| `GCP_WORKLOAD_IDENTITY_PROVIDER`, `GCP_DEPLOY_SERVICE_ACCOUNT`, `GCP_RUNTIME_SERVICE_ACCOUNT` | printed by the script |
| `VITE_FIREBASE_API_KEY`, `VITE_FIREBASE_AUTH_DOMAIN`, `VITE_FIREBASE_PROJECT_ID`, `VITE_FIREBASE_APP_ID` | same as `frontend/.env` |
| `FIREBASE_AUTH_PROJECT_ID` | *optional*; defaults to `GCP_PROJECT_ID` |

These are **variables, not secrets**, because none of them is sensitive. The Firebase web config is built into the public JavaScript bundle anyway, and access is controlled by Auth and the backend.

Under **Settings → Environments**, create an environment named `production`. Here you can require an approval before each deploy.

### 4. First deploy

Merge to `main`, or run the workflow by hand. When it finishes, the log prints the URL, `https://<service>-<project-number>.<region>.run.app`.

### 5. Allow sign-in from the new URL

In the Firebase console, go to **Authentication → Settings → Authorized domains** and add `<service>-<project-number>.<region>.run.app`. Until you do, sign-in on the deployed site fails with an "unauthorized domain" error.

## Optional: Gmail reminders

The deployed app uses the simulated email provider until you enable this.

1. In **Google Cloud console → APIs & Services → Credentials**, create an OAuth client of type *Web application*. Add the redirect URI `https://<your-cloud-run-url>/api/gmail/callback`.
2. Store the two secret values in Secret Manager. They never go through GitHub:
   ```sh
   printf %s '<client-secret>' | gcloud secrets create gmail-oauth-client-secret --data-file=-
   openssl rand -base64 32 | tr -d '\n' | gcloud secrets create gmail-oauth-token-encryption-key --data-file=-
   for s in gmail-oauth-client-secret gmail-oauth-token-encryption-key; do
     gcloud secrets add-iam-policy-binding $s \
       --member serviceAccount:roommate-expenses-runtime@<project-id>.iam.gserviceaccount.com \
       --role roles/secretmanager.secretAccessor
   done
   ```
   Don't change the encryption key afterwards. Stored Gmail grants are encrypted with it, and changing it means every user has to reconnect.
3. Add these repository variables:

   | Variable | Value |
   |---|---|
   | `GMAIL_OAUTH_ENABLED` | `true` |
   | `GMAIL_OAUTH_CLIENT_ID` | the OAuth client ID |
   | `GMAIL_OAUTH_REDIRECT_URI` | `https://<your-cloud-run-url>/api/gmail/callback` |
   | `EMAIL_PROVIDER` | `gmail` |

4. Re-run the deploy workflow.

## Operating it

- **Logs:**
  ```sh
  gcloud run services logs read roommate-expenses --region us-east1
  ```
  Or use Cloud Run → the service → Logs in the console.
- **Roll back:** in Cloud Run → Revisions, send 100% of traffic to an earlier revision, or re-run the deploy workflow for an older commit.
- **Costs:** the service scales to zero when idle (`--min-instances 0`), so the first request after a quiet period takes a few seconds while Java starts. Set `--min-instances 1` in `deploy.yml` to avoid that, at the cost of paying for an always-on instance.
- **Build the same image locally:**
  ```sh
  set -a; source frontend/.env; set +a
  docker build --build-arg VITE_FIREBASE_API_KEY --build-arg VITE_FIREBASE_AUTH_DOMAIN \
    --build-arg VITE_FIREBASE_PROJECT_ID --build-arg VITE_FIREBASE_APP_ID -t roommate-expenses .
  ```
