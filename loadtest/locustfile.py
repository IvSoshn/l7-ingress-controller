from locust import HttpUser, task, between
import json
import os
import random

PREDICT_PATH = os.getenv("PREDICT_PATH", "/api/predict")
THINK_MIN = float(os.getenv("THINK_MIN", "0.1"))
THINK_MAX = float(os.getenv("THINK_MAX", "0.5"))


class IngressUser(HttpUser):
    wait_time = between(THINK_MIN, THINK_MAX)

    @task
    def predict(self):
        payload = {
            "user_id": random.randint(1, 1_000_000),
            "amount": random.randint(100, 100_000),
            "features": [random.random() for _ in range(8)],
        }
        with self.client.post(
            PREDICT_PATH,
            data=json.dumps(payload),
            headers={"Content-Type": "application/json"},
            catch_response=True,
        ) as response:
            if response.status_code != 200:
                response.failure(f"HTTP {response.status_code}: {response.text[:200]}")
                return
            try:
                body = response.json()
            except Exception:
                response.failure("response is not JSON")
                return
            if "model_version" not in body:
                response.failure(f"unexpected body: {body}")
                return
            response.success()
