#!/usr/bin/env bash
# One-time GCP setup for deploying with GitHub Actions. Safe to re-run: existing resources are reused.
# Usage: PROJECT_ID=my-project ./scripts/gcp-setup.sh   (see DEPLOY.md)
set -euo pipefail
# Never wait on an interactive gcloud prompt; fail with a message instead.
export CLOUDSDK_CORE_DISABLE_PROMPTS=1

PROJECT_ID="${PROJECT_ID:?Set PROJECT_ID to your GCP/Firebase project id}"
REGION="${REGION:-us-east1}"
SERVICE="${SERVICE:-roommate-expenses}"
REPOSITORY="${REPOSITORY:-roommate-expenses}"
GITHUB_REPO="${GITHUB_REPO:-$(git remote get-url origin | sed -E 's#(git@github.com:|https://github.com/)##; s#\.git$##')}"
POOL=github
PROVIDER=github-actions
DEPLOY_SA="github-deployer@$PROJECT_ID.iam.gserviceaccount.com"
RUNTIME_SA="$SERVICE-runtime@$PROJECT_ID.iam.gserviceaccount.com"

# Existence checks: hide the expected "not found" output, and never read from the terminal.
exists() { "$@" </dev/null >/dev/null 2>&1; }
gcloud config set project "$PROJECT_ID" >/dev/null
PROJECT_NUMBER=$(gcloud projects describe "$PROJECT_ID" --format 'value(projectNumber)')
echo "Project $PROJECT_ID ($PROJECT_NUMBER), region $REGION, GitHub repo $GITHUB_REPO"

echo "== Enabling APIs"
gcloud services enable run.googleapis.com artifactregistry.googleapis.com firestore.googleapis.com \
  firebaserules.googleapis.com secretmanager.googleapis.com iamcredentials.googleapis.com \
  sts.googleapis.com cloudresourcemanager.googleapis.com serviceusage.googleapis.com

echo "== Firestore (Native mode)"
if ! exists gcloud firestore databases describe --database='(default)'; then
  gcloud firestore databases create --database='(default)' --location="$REGION" --type=firestore-native
fi

echo "== Artifact Registry"
exists gcloud artifacts repositories describe "$REPOSITORY" --location "$REGION" ||
  gcloud artifacts repositories create "$REPOSITORY" --location "$REGION" --repository-format docker \
    --description "Roommate Expenses images"

echo "== Service accounts"
exists gcloud iam service-accounts describe "$DEPLOY_SA" ||
  gcloud iam service-accounts create github-deployer --display-name "GitHub Actions deployer"
exists gcloud iam service-accounts describe "$RUNTIME_SA" ||
  gcloud iam service-accounts create "$SERVICE-runtime" --display-name "Roommate Expenses Cloud Run runtime"

# The running app only needs to read and write Firestore.
gcloud projects add-iam-policy-binding "$PROJECT_ID" --member "serviceAccount:$RUNTIME_SA" \
  --role roles/datastore.user --condition None >/dev/null

# The deployer pushes images, deploys Cloud Run, and publishes Firestore rules and indexes.
for role in roles/run.admin roles/artifactregistry.writer roles/datastore.indexAdmin \
  roles/firebaserules.admin roles/serviceusage.serviceUsageConsumer; do
  gcloud projects add-iam-policy-binding "$PROJECT_ID" --member "serviceAccount:$DEPLOY_SA" \
    --role "$role" --condition None >/dev/null
done
# ...and may run the service as the runtime account, but not as anything else.
gcloud iam service-accounts add-iam-policy-binding "$RUNTIME_SA" \
  --member "serviceAccount:$DEPLOY_SA" --role roles/iam.serviceAccountUser >/dev/null

echo "== Workload Identity Federation (GitHub OIDC, no key files)"
exists gcloud iam workload-identity-pools describe "$POOL" --location global ||
  gcloud iam workload-identity-pools create "$POOL" --location global --display-name "GitHub Actions"
exists gcloud iam workload-identity-pools providers describe "$PROVIDER" --location global --workload-identity-pool "$POOL" ||
  gcloud iam workload-identity-pools providers create-oidc "$PROVIDER" --location global \
    --workload-identity-pool "$POOL" --display-name "GitHub repository" \
    --issuer-uri "https://token.actions.githubusercontent.com" \
    --attribute-mapping "google.subject=assertion.sub,attribute.repository=assertion.repository,attribute.ref=assertion.ref" \
    --attribute-condition "assertion.repository == '$GITHUB_REPO'"
# Only workflows in this repository can act as the deployer.
gcloud iam service-accounts add-iam-policy-binding "$DEPLOY_SA" --role roles/iam.workloadIdentityUser \
  --member "principalSet://iam.googleapis.com/projects/$PROJECT_NUMBER/locations/global/workloadIdentityPools/$POOL/attribute.repository/$GITHUB_REPO" >/dev/null

cat <<EOF

Done. Add these as GitHub repository variables (Settings → Secrets and variables → Actions → Variables):

  GCP_PROJECT_ID                  $PROJECT_ID
  GCP_REGION                      $REGION
  CLOUD_RUN_SERVICE               $SERVICE
  ARTIFACT_REPOSITORY             $REPOSITORY
  GCP_WORKLOAD_IDENTITY_PROVIDER  projects/$PROJECT_NUMBER/locations/global/workloadIdentityPools/$POOL/providers/$PROVIDER
  GCP_DEPLOY_SERVICE_ACCOUNT      $DEPLOY_SA
  GCP_RUNTIME_SERVICE_ACCOUNT     $RUNTIME_SA

Plus the VITE_FIREBASE_* values from your frontend/.env (see DEPLOY.md).
After the first deploy, the app URL will be: https://$SERVICE-$PROJECT_NUMBER.$REGION.run.app
EOF
