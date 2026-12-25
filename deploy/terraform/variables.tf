variable "kubeconfig_path" {
  type    = string
  default = "~/.kube/config"
}
variable "kube_context" {
  type    = string
  default = null
}
variable "namespace" {
  type    = string
  default = "infralio"
}
variable "api_host" { type = string }
variable "console_host" { type = string }
variable "database_url" {
  type        = string
  description = "JDBC URL of the external PostgreSQL, e.g. jdbc:postgresql://host:5432/infralio"
}
variable "database_user" {
  type    = string
  default = "infralio"
}
variable "db_password" {
  type      = string
  sensitive = true
}
variable "redis_url" {
  type      = string
  sensitive = true
}
variable "jwt_secret" {
  type      = string
  sensitive = true
  default   = ""
}
variable "encryption_key" {
  type        = string
  sensitive   = true
  default     = ""
  description = "base64 of 32 bytes. Leave empty to generate (stored in state)."
}
variable "smtp_password" {
  type      = string
  sensitive = true
  default   = ""
}
variable "deployment_mode" {
  type    = string
  default = "self-hosted"
  validation {
    condition     = contains(["self-hosted", "cloud"], var.deployment_mode)
    error_message = "deployment_mode must be self-hosted or cloud."
  }
}
variable "backend_image_repository" { type = string }
variable "console_image_repository" { type = string }
variable "image_tag" {
  type    = string
  default = "0.1.0"
}
variable "s3_endpoint" {
  type        = string
  default     = ""
  description = "Set to use S3/MinIO storage (enables backend scale-out); empty = filesystem with 1 replica."
}
variable "s3_bucket" {
  type    = string
  default = "infralio"
}
variable "backend_replicas" {
  type    = number
  default = 2
}
variable "s3_access_key" {
  type      = string
  sensitive = true
  default   = ""
}
variable "s3_secret_key" {
  type      = string
  sensitive = true
  default   = ""
}
