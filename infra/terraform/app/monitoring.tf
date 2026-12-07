locals {
  # PromQL selector for this service's Cloud Run metrics
  run_selector = "monitored_resource=\"cloud_run_revision\",service_name=\"${google_cloud_run_v2_service.api.name}\""
  api_host     = trimprefix(google_cloud_run_v2_service.api.uri, "https://")
}

resource "google_monitoring_notification_channel" "email" {
  display_name = "Trebol API alerts"
  type         = "email"
  labels = {
    email_address = var.alert_email
  }
}

# ---- Uptime check: probes readiness from several regions every minute ----
resource "google_monitoring_uptime_check_config" "api" {
  display_name = "trebol-api readiness"
  timeout      = "10s"
  period       = "60s"

  http_check {
    path         = "/actuator/health/readiness"
    port         = 443
    use_ssl      = true
    validate_ssl = true
  }

  monitored_resource {
    type = "uptime_url"
    labels = {
      project_id = var.project_id
      host       = local.api_host
    }
  }
}

resource "google_monitoring_alert_policy" "uptime" {
  display_name          = "trebol-api is down"
  combiner              = "OR"
  notification_channels = [google_monitoring_notification_channel.email.id]

  conditions {
    display_name = "Uptime check failing"
    condition_threshold {
      filter          = "metric.type=\"monitoring.googleapis.com/uptime_check/check_passed\" AND resource.type=\"uptime_url\" AND metric.label.check_id=\"${google_monitoring_uptime_check_config.api.uptime_check_id}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 1
      duration        = "120s"
      aggregations {
        alignment_period     = "60s"
        per_series_aligner   = "ALIGN_NEXT_OLDER"
        cross_series_reducer = "REDUCE_COUNT_FALSE"
        group_by_fields      = ["resource.label.host"]
      }
      trigger {
        count = 1
      }
    }
  }
}

resource "google_monitoring_alert_policy" "error_rate" {
  display_name          = "trebol-api 5xx rate > 1%"
  combiner              = "OR"
  notification_channels = [google_monitoring_notification_channel.email.id]

  conditions {
    display_name = "5xx ratio over 5 minutes"
    condition_prometheus_query_language {
      query    = "sum(rate(run_googleapis_com:request_count{${local.run_selector},response_code_class=\"5xx\"}[5m])) / sum(rate(run_googleapis_com:request_count{${local.run_selector}}[5m])) > 0.01"
      duration = "300s"
    }
  }
}

resource "google_monitoring_alert_policy" "latency" {
  display_name          = "trebol-api P95 latency > 500 ms"
  combiner              = "OR"
  notification_channels = [google_monitoring_notification_channel.email.id]

  conditions {
    display_name = "P95 request latency"
    condition_prometheus_query_language {
      query    = "histogram_quantile(0.95, sum by (le) (rate(run_googleapis_com:request_latencies_bucket{${local.run_selector}}[5m]))) > 500"
      duration = "300s"
    }
  }
}

resource "google_monitoring_alert_policy" "cpu" {
  display_name          = "trebol-api CPU > 80%"
  combiner              = "OR"
  notification_channels = [google_monitoring_notification_channel.email.id]

  conditions {
    display_name = "P95 container CPU utilization"
    condition_prometheus_query_language {
      query    = "histogram_quantile(0.95, sum by (le) (rate(run_googleapis_com:container_cpu_utilizations_bucket{${local.run_selector}}[5m]))) > 0.8"
      duration = "300s"
    }
  }
}

# ---- Dashboard ----
resource "google_monitoring_dashboard" "api" {
  dashboard_json = jsonencode({
    displayName = "Trebol API"
    mosaicLayout = {
      columns = 12
      tiles = [for i, w in [
        { title = "Requests per second", q = "sum(rate(run_googleapis_com:request_count{${local.run_selector}}[1m]))" },
        { title = "5xx per second", q = "sum(rate(run_googleapis_com:request_count{${local.run_selector},response_code_class=\"5xx\"}[1m]))" },
        { title = "P95 latency (ms)", q = "histogram_quantile(0.95, sum by (le) (rate(run_googleapis_com:request_latencies_bucket{${local.run_selector}}[1m])))" },
        { title = "Instances", q = "sum(run_googleapis_com:container_instance_count{${local.run_selector}})" },
        { title = "CPU utilization (P95)", q = "histogram_quantile(0.95, sum by (le) (rate(run_googleapis_com:container_cpu_utilizations_bucket{${local.run_selector}}[1m])))" },
        { title = "Memory utilization (P95)", q = "histogram_quantile(0.95, sum by (le) (rate(run_googleapis_com:container_memory_utilizations_bucket{${local.run_selector}}[1m])))" },
        { title = "Cloud SQL CPU", q = "avg(cloudsql_googleapis_com:database_cpu_utilization{monitored_resource=\"cloudsql_database\",database_id=\"${var.project_id}:${google_sql_database_instance.main.name}\"})" },
        { title = "Cloud SQL connections", q = "sum(cloudsql_googleapis_com:database_network_connections{monitored_resource=\"cloudsql_database\",database_id=\"${var.project_id}:${google_sql_database_instance.main.name}\"})" },
        ] : {
        xPos   = (i % 2) * 6
        yPos   = floor(i / 2) * 4
        width  = 6
        height = 4
        widget = {
          title = w.title
          xyChart = {
            dataSets = [{
              plotType        = "LINE"
              timeSeriesQuery = { prometheusQuery = w.q }
            }]
          }
        }
      }]
    }
  })
}
