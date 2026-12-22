$ErrorActionPreference = "Stop"

Set-Location (Join-Path $PSScriptRoot "..")
New-Item -ItemType Directory -Force -Path "loadtest\results" | Out-Null

$Rate = if ($env:RATE) { $env:RATE } else { "200" }
$Duration = if ($env:DURATION) { $env:DURATION } else { "30s" }
$K6Image = if ($env:K6_IMAGE) { $env:K6_IMAGE } else { "grafana/k6:latest" }
$Suffix = if ($env:SUFFIX) { $env:SUFFIX } else { "" }

function Wait-Ingress {
    Write-Host "Waiting for ingress health..."
    for ($i = 0; $i -lt 60; $i++) {
        try {
            Invoke-WebRequest -UseBasicParsing -Uri "http://localhost:8080/actuator/health" -TimeoutSec 2 | Out-Null
            return
        } catch {
            Start-Sleep -Seconds 2
        }
    }
    throw "Ingress did not become healthy"
}

function Run-K6([string]$Label) {
    Write-Host "Running k6: $Label ($Rate req/s for $Duration)"
    docker run --rm --add-host=host.docker.internal:host-gateway `
        -e "BASE_URL=http://host.docker.internal:8080" `
        -e "RATE=$Rate" `
        -e "DURATION=$Duration" `
        -v "${PWD}\loadtest:/scripts" `
        -v "${PWD}\loadtest\results:/results" `
        $K6Image run --summary-export "/results/$Label$Suffix.json" /scripts/k6.js
}

Write-Host "== Baseline: mirroring disabled =="
docker compose -f docker-compose.yaml -f docker-compose.baseline.yaml up -d --build
Wait-Ingress
Run-K6 "baseline"

Write-Host "== Experiment: 10% mirroring =="
docker compose -f docker-compose.yaml up -d --build
Wait-Ingress
Run-K6 "mirror"

Write-Host "== Done =="
Write-Host "Summaries: loadtest/results/baseline$Suffix.json, loadtest/results/mirror$Suffix.json"
python loadtest/analyze.py "loadtest/results/baseline$Suffix.json" "loadtest/results/mirror$Suffix.json"
python loadtest/drop_report.py
