// API 설정
const API_BASE_URL = process.env.REACT_APP_API_URL || 'http://localhost:8080';

export const API_ENDPOINTS = {
  // 인증 관련
  LOGIN: `${API_BASE_URL}/auth/login`,
  REGISTER: `${API_BASE_URL}/auth/register`,
  LOGOUT: `${API_BASE_URL}/auth/logout`,
  
  // 기차 예매
  TRAIN_SEARCH: `${API_BASE_URL}/api/trains/search`,
  TRAIN_BOOK: `${API_BASE_URL}/api/trains/book`,
  
  // 버스 예매
  BUS_SEARCH: `${API_BASE_URL}/api/buses/search`,
  BUS_BOOK: `${API_BASE_URL}/api/buses/book`,
  
  // 티켓 확인
  TICKET_CHECK: `${API_BASE_URL}/api/tickets/check`,
  
  // 결제
  PAYMENT: `${API_BASE_URL}/api/payment`,
  PAYMENT_COMPLETE: `${API_BASE_URL}/api/payment/complete`,
};

export default API_BASE_URL;
