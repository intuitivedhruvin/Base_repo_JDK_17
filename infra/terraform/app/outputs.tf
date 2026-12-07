output "url" {
  value = google_cloud_run_v2_service.api.uri
}

output "dashboard" {
  value = "https://console.cloud.google.com/monitoring/dashboards/builder/${element(split("/", google_monitoring_dashboard.api.id), 3)}?project=${var.project_id}"
}

output "db_connection_name" {
  value = google_sql_database_instance.main.connection_name
}
