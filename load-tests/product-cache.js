import http from 'k6/http';
import { check } from 'k6';

export const options = {
  vus: 5, duration: '10s',
  thresholds: { http_req_failed: ['rate==0'], checks: ['rate==1'] }
};

export default function () {
  const url = (__ENV.BASE_URL || 'http://gateway:8080') + '/api/products/' + __ENV.PRODUCT;
  const response = http.get(url, { headers: { Authorization: 'Bearer ' + __ENV.TOKEN } });
  check(response, { 'correct product': r => r.status === 200 && r.json('id') === Number(__ENV.PRODUCT) });
}
