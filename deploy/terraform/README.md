# Terraform
Deploys the Helm chart onto an existing cluster (no cloud-specific resources). `terraform init && terraform apply -var-file=prod.tfvars`.
Generated secrets are in Terraform state: configure an encrypted remote backend and restrict access to it.
For S3/MinIO storage set `s3_endpoint`, `s3_access_key`, `s3_secret_key`.
