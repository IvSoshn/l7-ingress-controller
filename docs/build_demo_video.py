#!/usr/bin/env python3
"""Build the 3–5 minute demo video from real captured assets.

Pipeline:
  1. render a 1920x1080 frame per scene with PIL;
  2. synthesize Russian narration per scene with Windows SAPI (Microsoft Irina);
  3. encode each scene with ffmpeg and concatenate into MP4.

Run after `docker compose up -d` and `python docs/capture_demo_assets.py`.
"""
from __future__ import annotations

import json
import os
import subprocess
import sys
import time
import wave
from dataclasses import dataclass, field
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "demo_assets"
VIDEO = ROOT / "dist" / "demo"
FRAMES = VIDEO / "frames"
AUDIO = VIDEO / "audio"
CLIPS = VIDEO / "clips"
for folder in (VIDEO, FRAMES, AUDIO, CLIPS):
    folder.mkdir(parents=True, exist_ok=True)

W, H = 1920, 1080
BG_TOP = (8, 15, 28)
BG_BOTTOM = (13, 27, 44)
CARD = (17, 31, 50)
CARD_2 = (22, 40, 62)
ACCENT = (56, 189, 248)
CYAN = (125, 211, 252)
GREEN = (74, 222, 128)
AMBER = (251, 191, 36)
RED = (248, 113, 113)
TEXT = (226, 232, 240)
MUTED = (148, 163, 184)
WHITE = (248, 250, 252)

FONT_DIR = Path(r"C:\Windows\Fonts")
SEGOE = str(FONT_DIR / "segoeui.ttf")
SEGOE_B = str(FONT_DIR / "segoeuib.ttf")
SEGOE_SB = str(FONT_DIR / "seguisb.ttf")
CONSOLA = str(FONT_DIR / "consola.ttf")
CONSOLA_B = str(FONT_DIR / "consolab.ttf")


def font(path: str, size: int) -> ImageFont.FreeTypeFont:
    return ImageFont.truetype(path, size)


def read(name: str) -> str:
    return (ASSETS / name).read_text(encoding="utf-8").strip()


def gradient() -> Image.Image:
    image = Image.new("RGB", (W, H))
    pixels = image.load()
    for y in range(H):
        ratio = y / (H - 1)
        color = tuple(int(BG_TOP[i] + (BG_BOTTOM[i] - BG_TOP[i]) * ratio) for i in range(3))
        for x in range(W):
            pixels[x, y] = color
    glow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    draw = ImageDraw.Draw(glow)
    draw.ellipse((1000, -300, 1900, 500), fill=(30, 120, 190, 55))
    draw.ellipse((-300, 600, 700, 1300), fill=(20, 90, 150, 40))
    glow = glow.filter(ImageFilter.GaussianBlur(150))
    return Image.alpha_composite(image.convert("RGBA"), glow).convert("RGB")


def wrap(draw: ImageDraw.ImageDraw, text: str, fnt: ImageFont.FreeTypeFont, width: int) -> list[str]:
    words = text.split()
    lines: list[str] = []
    current = ""
    for word in words:
        candidate = f"{current} {word}".strip()
        if draw.textlength(candidate, font=fnt) <= width:
            current = candidate
        else:
            if current:
                lines.append(current)
            current = word
    if current:
        lines.append(current)
    return lines


def fit_text(draw: ImageDraw.ImageDraw, text: str, fnt: ImageFont.FreeTypeFont, width: int) -> str:
    if draw.textlength(text, font=fnt) <= width:
        return text
    suffix = "…"
    while text and draw.textlength(text + suffix, font=fnt) > width:
        text = text[:-1]
    return text + suffix


def card(draw: ImageDraw.ImageDraw, box: tuple[int, int, int, int], radius: int = 18,
         fill=CARD, outline=(40, 66, 94)) -> None:
    draw.rounded_rectangle(box, radius=radius, fill=fill, outline=outline, width=2)


def header(draw: ImageDraw.ImageDraw, title: str, subtitle: str, index: int, total: int) -> None:
    draw.rounded_rectangle((100, 48, 360, 84), radius=14, fill=(20, 45, 70), outline=(38, 90, 130))
    draw.text((120, 55), "SAFE-DEPLOY GATEWAY", font=font(SEGOE_B, 17), fill=ACCENT)
    draw.text((W - 190, 56), f"{index:02d} / {total:02d}", font=font(SEGOE_SB, 20), fill=MUTED)
    draw.text((100, 100), title, font=font(SEGOE_B, 48), fill=WHITE)
    draw.text((102, 160), subtitle, font=font(SEGOE, 25), fill=MUTED)
    draw.line((100, 202, 380, 202), fill=ACCENT, width=3)


def footer(draw: ImageDraw.ImageDraw, narration: str, index: int, total: int) -> None:
    if narration:
        fnt = font(SEGOE, 22)
        lines = wrap(draw, narration, fnt, 1660)
        lines = lines[:3]
        box_top = 895
        height = 24 + len(lines) * 31
        draw.rounded_rectangle((100, box_top, W - 100, box_top + height), radius=16,
                               fill=(10, 20, 34), outline=(32, 54, 76))
        y = box_top + 12
        for line in lines:
            draw.text((126, y), line, font=fnt, fill=(203, 213, 225))
            y += 31
    progress = (index - 1) / max(1, total - 1)
    draw.line((100, 1044, W - 100, 1044), fill=(30, 50, 70), width=4)
    draw.line((100, 1044, 100 + int((W - 200) * progress), 1044), fill=ACCENT, width=4)
    draw.text((W - 520, 1052), "L7 Ingress Controller  ·  live demo", font=font(SEGOE, 17), fill=MUTED)


def terminal(draw: ImageDraw.ImageDraw, lines: list[tuple[str, str, tuple[int, int, int]]],
             box: tuple[int, int, int, int] = (90, 226, 1830, 890), title: str = "l7-ingress — demo shell") -> None:
    x1, y1, x2, y2 = box
    draw.rounded_rectangle((x1 + 8, y1 + 10, x2 + 8, y2 + 10), radius=18, fill=(4, 9, 16))
    draw.rounded_rectangle(box, radius=18, fill=(7, 13, 23), outline=(38, 60, 84), width=2)
    draw.rounded_rectangle((x1, y1, x2, y1 + 46), radius=18, fill=(17, 28, 44))
    draw.rectangle((x1, y1 + 30, x2, y1 + 46), fill=(17, 28, 44))
    for i, color in enumerate(((248, 113, 113), (251, 191, 36), (74, 222, 128))):
        draw.ellipse((x1 + 18 + i * 24, y1 + 16, x1 + 30 + i * 24, y1 + 28), fill=color)
    draw.text((x1 + 110, y1 + 12), title, font=font(SEGOE, 18), fill=MUTED)

    count = len(lines)
    size = 27 if count <= 12 else 24 if count <= 16 else 21 if count <= 21 else 18
    line_height = int(size * 1.42)
    y = y1 + 68
    max_width = x2 - x1 - 64
    for prompt, rest, color in lines:
        if y + line_height > y2 - 18:
            break
        x = x1 + 28
        if prompt:
            draw.text((x, y), prompt, font=font(CONSOLA_B, size), fill=ACCENT)
            x += int(draw.textlength(prompt + " ", font=font(CONSOLA_B, size)))
        draw.text((x, y), fit_text(draw, rest, font(CONSOLA, size), max_width - (x - x1 - 28)),
                  font=font(CONSOLA, size), fill=color)
        y += line_height
    draw.rectangle((x1 + 28, y + 4, x1 + 40, y + size + 4), fill=ACCENT)


def stat_card(draw: ImageDraw.ImageDraw, box: tuple[int, int, int, int], value: str, label: str,
              color=ACCENT, note: str = "") -> None:
    x1, y1, x2, y2 = box
    card(draw, box, fill=CARD_2)
    draw.text((x1 + 28, y1 + 22), value, font=font(SEGOE_B, 54), fill=color)
    draw.text((x1 + 30, y1 + 88), label, font=font(SEGOE_SB, 22), fill=TEXT)
    if note:
        draw.text((x1 + 30, y1 + 122), note, font=font(SEGOE, 18), fill=MUTED)


def bullet_card(draw: ImageDraw.ImageDraw, box: tuple[int, int, int, int], title: str, body: str,
                color=ACCENT) -> None:
    x1, y1, x2, y2 = box
    card(draw, box)
    draw.ellipse((x1 + 26, y1 + 26, x1 + 42, y1 + 42), fill=color)
    draw.text((x1 + 58, y1 + 20), title, font=font(SEGOE_B, 25), fill=WHITE)
    fnt = font(SEGOE, 20)
    lines = wrap(draw, body, fnt, x2 - x1 - 80)
    y = y1 + 62
    for line in lines[:4]:
        draw.text((x1 + 30, y), line, font=fnt, fill=(180, 196, 214))
        y += 28


def paste_fit(image: Image.Image, box: tuple[int, int, int, int]) -> None:
    x1, y1, x2, y2 = box
    target_w, target_h = x2 - x1, y2 - y1
    ratio = min(target_w / image.width, target_h / image.height)
    size = (int(image.width * ratio), int(image.height * ratio))
    resized = image.resize(size, Image.LANCZOS)
    x = x1 + (target_w - size[0]) // 2
    y = y1 + (target_h - size[1]) // 2
    frame = Image.new("RGB", (size[0] + 8, size[1] + 8), (20, 40, 60))
    frame.paste(resized, (4, 4))
    return frame, x, y


@dataclass
class Scene:
    key: str
    title: str
    subtitle: str
    narration: str
    kind: str
    data: dict = field(default_factory=dict)


def scene_intro() -> Scene:
    return Scene(
        "intro", "", "", "Это демонстрация Safe-Deploy Gateway. L7 ingress-контроллер "
        "безопасно внедряет новые ML-модели: продуктивный трафик идёт в стабильную версию, "
        "а его копия асинхронно уходит в тестовую.", "intro",
    )


def scene_problem() -> Scene:
    return Scene(
        "problem", "Зачем это нужно", "Проверить новую модель на реальном трафике — и не уронить прод",
        "Обновлять ML-модели страшно: ошибка в проде стоит миллионов, а синтетические тесты "
        "не воспроизводят реальные запросы. Нужен способ проверить новую версию на живом "
        "трафике, не рискуя пользователями.",
        "bullets",
        {"items": [
            ("Цена ошибки", "Баг в новой модели — потерянные заказы, деньги и репутация."),
            ("Синтетика не спасает", "Staging не воспроизводит реальные распределения и пики."),
            ("Нужен shadow", "Копия запроса уходит в тест, клиент получает ответ прода."),
        ]},
    )


def scene_architecture() -> Scene:
    return Scene(
        "architecture", "Архитектура: два пути, один ответ", "Hot path не ждёт cold path",
        "Ingress принимает запрос, выбирает маршрут по пути, заголовкам, query и cookies, "
        "проксирует его в прод и возвращает ответ. Параллельно копия ставится в bounded-очередь "
        "и обрабатывается отдельным пулом. База и зеркало не блокируют основной путь.",
        "architecture", {},
    )


def scene_stack() -> Scene:
    rows = []
    for line in read("compose_ps.txt").splitlines():
        line = line.replace("\t", "    ")
        if line.startswith("NAME"):
            rows.append(("$", line.lower(), MUTED))
        else:
            rows.append(("", line, GREEN if "healthy" in line else TEXT))
    return Scene(
        "stack", "Одна команда — весь стенд", "Docker Compose: ingress, stub, Postgres, Prometheus, Grafana",
        "Весь стенд поднимается одной командой docker compose. Внутри ingress, stub-сервис, "
        "PostgreSQL, Prometheus и Grafana. Все контейнеры здоровы.",
        "terminal", {"lines": rows},
    )


def scene_routing_generic() -> Scene:
    body = json.loads(read("route_generic.txt"))
    lines = [
        ("$", "curl -s -X POST localhost:8080/api/predict \\", CYAN),
        ("", "  -H 'Content-Type: application/json' -d '{\"user_id\":123}'", CYAN),
        ("", f"HTTP 200  model_version={body['model_version']}  probability={body['probability']}", GREEN),
        ("", read("route_generic.txt"), TEXT),
        ("#", "prefix /api/predict → prod stub", MUTED),
    ]
    return Scene(
        "routing_generic", "Маршрутизация: path", "Prefix-маршрут уходит в стабильную модель",
        "Проверяем маршрутизацию. Обычный POST на /api/predict уходит в стабильную модель v1 "
        "и возвращает предсказание.", "terminal", {"lines": lines},
    )


def scene_routing_canary() -> Scene:
    body = json.loads(read("route_canary.txt"))
    lines = [
        ("$", "curl -s -X POST localhost:8080/api/predict \\", CYAN),
        ("", "  -H 'X-User-Beta: true' -H 'Content-Type: application/json' -d '{...}'", CYAN),
        ("", f"HTTP 200  model_version={body['model_version']}", GREEN),
        ("", read("route_canary.txt"), TEXT),
        ("#", "header condition adds specificity → canary route wins", MUTED),
    ]
    return Scene(
        "routing_canary", "Canary по заголовку", "Тот же URL, но X-User-Beta: true",
        "Добавляем заголовок X-User-Beta. Срабатывает более специфичный маршрут, и тот же путь "
        "уходит в канареечную модель v2-beta. Это canary release без изменения URL.",
        "terminal", {"lines": lines},
    )


def scene_routing_regex() -> Scene:
    lines = [
        ("$", "curl -s localhost:8080/api/items/42", CYAN),
        ("", read("route_regex.txt"), GREEN),
        ("", "", TEXT),
        ("$", "curl -s 'localhost:8080/api/echo?version=v2' -H 'Cookie: session=beta'", CYAN),
        ("", '{"method":"GET","path":"/api/echo",', TEXT),
        ("", ' "query":{"version":"v2","x":"1"},', TEXT),
        ("", ' "headers":{"cookie":"session=beta",...}}', TEXT),
        ("#", "regex /api/items/[0-9]+   ·   query + cookie conditions", MUTED),
    ]
    return Scene(
        "routing_regex", "Regex, query и cookies", "Условия объединяются через AND, приоритет не зависит от порядка строк",
        "Regex-маршрут ловит /api/items/42. Запрос с query version=v2 и cookie session=beta "
        "выбирает отдельное правило. Условия объединяются через AND, а приоритет не зависит "
        "от порядка строк в YAML.",
        "terminal", {"lines": lines},
    )


def scene_mirroring() -> Scene:
    values = [int(part.strip()) for part in read("db_mirror.txt").split("|")]
    table = f"{values[0]:>7} | {values[1]:>8} | {values[2]:>10} | {values[3]:>6}"
    lines = [
        ("$", "for i in $(seq 1 100); do curl -s -o /dev/null -X POST .../api/predict; done", CYAN),
        ("", "", TEXT),
        ("$", "docker exec l7-postgres psql -c \"select ... from request_log\"", CYAN),
        ("", f"{'total':>7} | {'mirrored':>8} | {'mismatched':>10} | {'errors':>6}", MUTED),
        ("", "--------+----------+------------+-------", MUTED),
        ("", table, GREEN),
        ("", "", TEXT),
        ("#", "mirror requests are at-most-once; errors are not counted as mismatch", MUTED),
    ]
    return Scene(
        "mirroring", "Зеркалирование: 10% в shadow", "Ответ клиенту не ждёт mirror-backend",
        "Теперь зеркалирование. Примерно десять процентов копий уходит в shadow-модель. В базе "
        "видно: mirrored true, ответы сравниваются, mismatch фиксируется отдельно от ошибок "
        "транспорта. Очередь и in-flight после теста пусты.",
        "mirror", {"lines": lines},
    )


def scene_grafana() -> Scene:
    return Scene(
        "grafana", "Наблюдаемость: Prometheus + Grafana", "RPS, p50/p95/p99, ошибки, зеркало, CPU и heap",
        "Смотрим Grafana. Здесь RPS, p50, p95, p99, ошибки, принятые и завершённые зеркала, "
        "mismatch, очередь и in-flight, CPU и heap. Метрики отдаются в Prometheus, дашборд "
        "подхватывается автоматически.", "grafana", {},
    )


def scene_degradation() -> Scene:
    lines = [
        ("$", "for i in $(seq 1 4); do curl -s -o /dev/null -w '%{http_code} ' .../api/limited; done", CYAN),
        ("", read("rate_limit.txt"), AMBER),
        ("", "", TEXT),
        ("$", "docker stop l7-stub && curl -i -X POST .../api/predict", CYAN),
        ("", "HTTP/1.1 503 Service Unavailable", RED),
        ("", "Retry-After: 1", AMBER),
        ("", '{"status":503,"error":"Service Unavailable","message":"backend unavailable"}', TEXT),
        ("#", "circuit breaker + timeouts protect the ingress", MUTED),
    ]
    return Scene(
        "degradation", "Graceful degradation", "429, 503 и Retry-After вместо зависания",
        "Проверяем деградацию. Маршрут с лимитом два запроса в секунду после burst возвращает "
        "429 с Retry-After. Если остановить backend, ingress отдаёт 503, а не зависает. "
        "Circuit breaker и таймауты не дают упавшему сервису забрать весь ingress.",
        "terminal", {"lines": lines},
    )


def scene_results() -> Scene:
    return Scene(
        "results", "Результаты: 200 req/s, 60 секунд", "k6, constant-arrival-rate, mirror 10%",
        "Результаты нагрузочного теста. На двухстах запросах в секунду p99 — девять и двадцать "
        "три миллисекунды без зеркалирования и девять и девять с десятью процентами зеркала. "
        "Разница в пределах шума. На трёхстах запросах хвост вырос до сорока двух миллисекунд — "
        "это граница запаса прототипа, и мы её не скрываем.",
        "results", {},
    )


def scene_outro() -> Scene:
    return Scene(
        "outro", "Что внутри", "Код, отчёт, тесты и нагрузочные скрипты",
        "Код, отчёт на тринадцать страниц, конфиги Prometheus и Grafana, нагрузочные скрипты и "
        "тесты — в репозитории. Ограничения и рекомендации по production — в отчёте. Спасибо "
        "за внимание.", "outro", {},
    )


SCENES = [scene_intro(), scene_problem(), scene_architecture(), scene_stack(),
          scene_routing_generic(), scene_routing_canary(), scene_routing_regex(),
          scene_mirroring(), scene_grafana(), scene_degradation(), scene_results(), scene_outro()]


def render_intro(scene: Scene, index: int, total: int) -> Image.Image:
    image = gradient()
    draw = ImageDraw.Draw(image)
    draw.rounded_rectangle((100, 95, 420, 135), radius=16, fill=(20, 45, 70), outline=(38, 90, 130))
    draw.text((124, 102), "L7 INGRESS  ·  LIVE DEMO", font=font(SEGOE_B, 18), fill=ACCENT)
    draw.text((100, 205), "Safe-Deploy Gateway", font=font(SEGOE_B, 88), fill=WHITE)
    draw.text((104, 318), "L7 Ingress Controller с безопасным", font=font(SEGOE, 40), fill=(190, 210, 230))
    draw.text((104, 372), "зеркалированием трафика", font=font(SEGOE, 40), fill=(190, 210, 230))
    draw.line((104, 452, 760, 452), fill=ACCENT, width=4)
    draw.text((104, 482), "Java 21 · Spring WebFlux/Netty · Docker Compose", font=font(SEGOE, 25), fill=MUTED)
    draw.text((104, 522), "Сошников Иван, ВГУ  ·  2026", font=font(SEGOE, 23), fill=MUTED)
    draw.text((104, 900), "Прототип · реальный трафик · честные метрики", font=font(SEGOE, 26),
              fill=(150, 200, 230))
    footer(draw, "", index, total)
    return image


def render_bullets(scene: Scene, index: int, total: int) -> Image.Image:
    image = gradient()
    draw = ImageDraw.Draw(image)
    header(draw, scene.title, scene.subtitle, index, total)
    items = scene.data["items"]
    y = 250
    for i, (title, body) in enumerate(items):
        bullet_card(draw, (100, y, 1150, y + 160), title, body,
                    [ACCENT, GREEN, AMBER][i % 3])
        y += 185
    stat_card(draw, (1210, 250, 1820, 410), "10%", "трафика в shadow", ACCENT,
              "настраиваемый ratio")
    stat_card(draw, (1210, 438, 1820, 598), "0", "блокировок основного пути", GREEN,
              "bounded queue + timeout")
    stat_card(draw, (1210, 626, 1820, 786), "1", "ответ клиенту", WHITE,
              "prod, а не shadow")
    footer(draw, scene.narration, index, total)
    return image


def render_architecture(scene: Scene, index: int, total: int) -> Image.Image:
    image = gradient()
    draw = ImageDraw.Draw(image)
    header(draw, scene.title, scene.subtitle, index, total)
    picture = Image.open(ROOT / "images" / "architecture.png").convert("RGB")
    frame, x, y = paste_fit(picture, (760, 235, 1830, 885))
    image.paste(frame, (x, y))
    bullets = [
        ("Hot path", "match → rate limit → circuit breaker → proxy", ACCENT),
        ("Cold path", "async log → bounded mirror pool → compare", GREEN),
        ("Гарантии", "timeouts, at-most-once, drop metrics", AMBER),
    ]
    yy = 260
    for title, body, color in bullets:
        card(draw, (100, yy, 700, yy + 150))
        draw.ellipse((126, yy + 28, 144, yy + 46), fill=color)
        draw.text((160, yy + 20), title, font=font(SEGOE_B, 27), fill=WHITE)
        line_y = yy + 66
        for line in wrap(draw, body, font(SEGOE, 20), 520)[:3]:
            draw.text((126, line_y), line, font=font(SEGOE, 20), fill=(180, 196, 214))
            line_y += 28
        yy += 175
    footer(draw, scene.narration, index, total)
    return image


def render_terminal(scene: Scene, index: int, total: int) -> Image.Image:
    image = gradient()
    draw = ImageDraw.Draw(image)
    header(draw, scene.title, scene.subtitle, index, total)
    terminal(draw, scene.data["lines"])
    footer(draw, scene.narration, index, total)
    return image


def render_mirror(scene: Scene, index: int, total: int) -> Image.Image:
    image = gradient()
    draw = ImageDraw.Draw(image)
    header(draw, scene.title, scene.subtitle, index, total)
    terminal(draw, scene.data["lines"], box=(70, 230, 1260, 880))
    stat_card(draw, (1300, 240, 1830, 400), "1 489", "из 15 149 запросов", ACCENT, "9.83% mirrored")
    stat_card(draw, (1300, 425, 1830, 585), "0", "ошибок mirror", GREEN, "timeout / queue_full / 5xx")
    stat_card(draw, (1300, 610, 1830, 770), "1 488", "mismatch", AMBER, "v1 vs v2-beta — ожидаемо")
    footer(draw, scene.narration, index, total)
    return image


def render_grafana(scene: Scene, index: int, total: int) -> Image.Image:
    image = gradient()
    draw = ImageDraw.Draw(image)
    header(draw, scene.title, scene.subtitle, index, total)
    screenshot = Image.open(ASSETS / "grafana.png").convert("RGB")
    frame, x, y = paste_fit(screenshot, (80, 235, 1180, 890))
    image.paste(frame, (x, y))
    items = [
        ("RPS", "200 req/s steady-state", ACCENT),
        ("p99", "9.09 ms с mirror 10%", GREEN),
        ("Mirror", "1.4k mismatch, 0 drops", AMBER),
        ("Resources", "CPU < 1 ядра, heap ~100 MiB", WHITE),
    ]
    yy = 245
    for title, body, color in items:
        card(draw, (1240, yy, 1830, yy + 140))
        draw.text((1268, yy + 18), title, font=font(SEGOE_B, 24), fill=color)
        for line in wrap(draw, body, font(SEGOE, 21), 500)[:2]:
            draw.text((1268, yy + 58), line, font=font(SEGOE, 21), fill=(185, 200, 218))
        yy += 160
    footer(draw, scene.narration, index, total)
    return image


def render_results(scene: Scene, index: int, total: int) -> Image.Image:
    image = gradient()
    draw = ImageDraw.Draw(image)
    header(draw, scene.title, scene.subtitle, index, total)
    chart = Image.open(ROOT / "images" / "loadtest-comparison.png").convert("RGB")
    frame, x, y = paste_fit(chart, (110, 235, 1810, 700))
    image.paste(frame, (x, y))
    stat_card(draw, (110, 720, 600, 870), "9.23 → 9.09", "p99, мс", GREEN, "Δ −1.45%, в пределах шума")
    stat_card(draw, (640, 720, 1130, 870), "0%", "HTTP-ошибок", ACCENT, "200 req/s, 60 c")
    stat_card(draw, (1170, 720, 1810, 870), "300 req/s", "граница запаса", AMBER,
              "p99 12.37 → 42.06 мс · описано в отчёте")
    footer(draw, scene.narration, index, total)
    return image


def render_outro(scene: Scene, index: int, total: int) -> Image.Image:
    image = gradient()
    draw = ImageDraw.Draw(image)
    header(draw, scene.title, scene.subtitle, index, total)
    items = [
        ("GitHub", "github.com/IvSoshn/l7-ingress-controller", ACCENT),
        ("Отчёт", "13 страниц · архитектура · нагрузка · ограничения", GREEN),
        ("Стенд", "Docker Compose · Prometheus · Grafana · k6", AMBER),
        ("Тесты", "24 теста: routing, proxy, mirror, timeout, 429/503", WHITE),
    ]
    y = 250
    for title, body, color in items:
        card(draw, (100, y, 1820, y + 120))
        draw.text((130, y + 22), title, font=font(SEGOE_B, 28), fill=color)
        draw.text((360, y + 28), body, font=font(SEGOE, 25), fill=(190, 205, 222))
        y += 140
    draw.text((100, 820), "Ограничения: TLS/HTTP2, PII-маскирование, Kubernetes CRD — roadmap.",
              font=font(SEGOE, 22), fill=MUTED)
    footer(draw, scene.narration, index, total)
    return image


RENDERERS = {
    "intro": render_intro,
    "bullets": render_bullets,
    "architecture": render_architecture,
    "terminal": render_terminal,
    "mirror": render_mirror,
    "grafana": render_grafana,
    "results": render_results,
    "outro": render_outro,
}


TTS_ENGINE = os.getenv("DEMO_TTS", "gtts").lower()


def synthesize(text: str, out: Path) -> None:
    text_file = out.with_suffix(".txt")
    text_file.write_text(text, encoding="utf-8-sig")

    if TTS_ENGINE == "human":
        if not out.exists():
            raise SystemExit(
                f"Human voiceover file missing: {out}\n"
                "Record each scene from docs/VOICEOVER.md into dist/demo/audio/scene_XX.wav"
            )
        return

    if TTS_ENGINE == "gtts":
        from gtts import gTTS

        mp3 = out.with_suffix(".mp3")
        gTTS(text=text, lang="ru", slow=False).save(str(mp3))
        subprocess.run([
            ffmpeg(), "-y", "-i", str(mp3), "-af", "atempo=0.94",
            "-ar", "22050", "-ac", "1", str(out)
        ], check=True, capture_output=True)
        return

    if TTS_ENGINE == "piper":
        model = Path(os.getenv(
            "PIPER_MODEL",
            str(AUDIO / "ru_RU-irina-medium.onnx"),
        ))
        if not model.exists():
            raise SystemExit(f"Piper model not found: {model}")
        subprocess.run([
            sys.executable, "-m", "piper", "-m", str(model),
            "-c", str(model) + ".json", "-i", str(text_file), "-f", str(out),
            "--length-scale", os.getenv("PIPER_LENGTH_SCALE", "1.05"),
        ], check=True, capture_output=True, timeout=180)
        return

    # Windows SAPI fallback: reliable but more robotic.
    script = AUDIO / "synth.ps1"
    if not script.exists():
        script.write_text(
            "param([string]$TextFile,[string]$OutFile)\n"
            "Add-Type -AssemblyName System.Speech\n"
            "$text = Get-Content -Raw -Encoding UTF8 $TextFile\n"
            "$s = New-Object System.Speech.Synthesis.SpeechSynthesizer\n"
            "$s.SelectVoice('Microsoft Irina Desktop')\n"
            "$s.Rate = -1\n"
            "$s.Volume = 100\n"
            "$s.SetOutputToWaveFile($OutFile)\n"
            "$s.Speak($text)\n"
            "$s.Dispose()\n",
            encoding="utf-8-sig",
        )
    subprocess.run(["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(script),
                    "-TextFile", str(text_file), "-OutFile", str(out)], check=True, timeout=180)


def wav_duration(path: Path) -> float:
    with wave.open(str(path), "rb") as handle:
        return handle.getnframes() / handle.getframerate()


def ffmpeg() -> str:
    import imageio_ffmpeg
    return imageio_ffmpeg.get_ffmpeg_exe()


def build() -> None:
    total = len(SCENES)
    durations = []
    for index, scene in enumerate(SCENES, 1):
        frame = RENDERERS[scene.kind](scene, index, total)
        frame_path = FRAMES / f"scene_{index:02d}.png"
        frame.save(frame_path)
        audio_path = AUDIO / f"scene_{index:02d}.wav"
        synthesize(scene.narration, audio_path)
        duration = wav_duration(audio_path) + 0.9
        durations.append(duration)
        print(f"{index:02d} {scene.key:16s} {duration:5.2f}s  {frame_path.name}  [{TTS_ENGINE}]")

    print(f"total narration: {sum(durations):.1f}s")
    executable = ffmpeg()
    clips = []
    for index, (scene, duration) in enumerate(zip(SCENES, durations), 1):
        frame = FRAMES / f"scene_{index:02d}.png"
        audio = AUDIO / f"scene_{index:02d}.wav"
        clip = CLIPS / f"scene_{index:02d}.mp4"
        fade = 0.35
        filter_complex = (
            f"[0:v]scale=1920:1080,format=yuv420p,"
            f"fade=t=in:st=0:d={fade},fade=t=out:st={duration - fade:.3f}:d={fade}[v];"
            f"[1:a]apad=pad_dur=0.9,atrim=0:{duration:.3f}[a]"
        )
        subprocess.run([
            executable, "-y", "-loop", "1", "-framerate", "30", "-i", str(frame),
            "-i", str(audio), "-filter_complex", filter_complex,
            "-map", "[v]", "-map", "[a]", "-t", f"{duration:.3f}",
            "-c:v", "libx264", "-preset", "medium", "-crf", "18",
            "-c:a", "aac", "-b:a", "192k", "-pix_fmt", "yuv420p",
            str(clip),
        ], check=True, capture_output=True)
        clips.append(clip)
        print(f"encoded {clip.name}")

    concat = VIDEO / "concat.txt"
    concat.write_text("\n".join(f"file '{clip.as_posix()}'" for clip in clips), encoding="utf-8")
    final = ROOT / "dist" / f"Safe-Deploy-Gateway-Demo-{TTS_ENGINE}.mp4"
    subprocess.run([
        executable, "-y", "-f", "concat", "-safe", "0", "-i", str(concat),
        "-c", "copy", "-movflags", "+faststart", str(final),
    ], check=True, capture_output=True)

    normalized = final.with_name(final.stem + "-normalized.mp4")
    subprocess.run([
        executable, "-y", "-i", str(final), "-c:v", "copy",
        "-af", "loudnorm=I=-16:TP=-1.5:LRA=11",
        "-ar", "48000", "-c:a", "aac", "-b:a", "192k",
        "-movflags", "+faststart", str(normalized),
    ], check=True, capture_output=True)
    normalized.replace(final)
    print(f"video: {final} ({final.stat().st_size / 1024 / 1024:.1f} MiB)")


if __name__ == "__main__":
    build()
