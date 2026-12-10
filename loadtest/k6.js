import http from 'k6/http';
import { check } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const RATE = Number(__ENV.RATE || 200);
const DURATION = __ENV.DURATION || '30s';

export const options = {
  scenarios: {
    steady: {
      executor: 'constant-arrival-rate',
      rate: RATE,
      timeUnit: '1s',
      duration: DURATION,
      preAllocatedVUs: Math.max(20, Math.ceil(RATE / 10)),
      maxVUs: Math.max(100, RATE * 2),
      gracefulStop: '10s',
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(99)<1000'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

const payload = JSON.stringify({
  user_id: 12345,
  amount: 5000,
  features: [0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8],
});

export default function () {
  const response = http.post(`${BASE_URL}/api/predict`, payload, {
    headers: { 'Content-Type': 'application/json' },
    tags: { name: 'predict' },
  });
  check(response, {
    'status is 200': (r) => r.status === 200,
    'body has model_version': (r) => {
      try {
        return r.json('model_version') !== undefined;
      } catch (e) {
        return false;
      }
    },
  });
}
