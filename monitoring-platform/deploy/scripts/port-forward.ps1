# Запуск всех port-forward для компонентов Monitoring Platform в minikube.
# Каждый компонент запускается в своём скрытом окне PowerShell.
# Используйте, если не хотите пользоваться NodePort (см. README: http://<minikube-ip>:<nodePort>).

$services = @(
    @{name="keycloak";      local=8080;  remote=8080},
    @{name="web-ui";        local=8083;  remote=8083},
    @{name="core-api";      local=8082;  remote=8082},
    @{name="api-gateway";   local=8086;  remote=8080},
    @{name="checker-worker";local=8084;  remote=8084},
    @{name="notification-service"; local=8085; remote=8085},
    @{name="prometheus";    local=9090;  remote=9090},
    @{name="grafana";       local=3000;  remote=3000},
    @{name="zipkin";        local=9411;  remote=9411},
    @{name="mailpit";       local=8025;  remote=8025}
)

Write-Host "Запуск port-forward для компонентов Monitoring Platform (пространство имён monitoring-platform)..." -ForegroundColor Cyan

foreach ($svc in $services) {
    $url = "http://localhost:$($svc.local)"
    Start-Process -FilePath "kubectl" -ArgumentList "port-forward","-n","monitoring-platform","svc/$($svc.name)","$($svc.local):$($svc.remote)" -WindowStyle Hidden
    Write-Host "  $($svc.name) -> $url" -ForegroundColor Green
}

Write-Host "`nВсе порт-форварды запущены в фоне. Чтобы остановить: Get-Process kubectl | Stop-Process -Force" -ForegroundColor Cyan
