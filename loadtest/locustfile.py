from locust import HttpUser, task, between

class IngressUser(HttpUser):
    # Пауза между запросами от 0.5 до 1 секунды
    wait_time = between(0.5, 1.0)
    
    # Наш тестовый endpoint
    @task
    def send_request(self):
        # Отправляем POST запрос на наш Ingress
        self.client.post("/api/test", 
                         data="Test payload for Load Testing", 
                         headers={"Content-Type": "text/plain"})