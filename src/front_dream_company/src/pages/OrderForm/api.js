/* 주문 폼 → Spring 백엔드 API 연결 */

import axios from "axios";

const BASE_URL = import.meta.env.VITE_API_BASE_URL || "http://localhost:8080";

export async function fetchClientInfo(cliCode) {
  const res = await axios.get(`${BASE_URL}/api/clients/${cliCode}/info`);
  return res.data; // { cliCode, cliCompName, cliManagerTel, cliUseType }
}

export async function loginClient(cliCode, password) {
  const res = await axios.post(`${BASE_URL}/api/clients/${cliCode}/login`, { password });
  return res.data; // {ok, mustChangePassword}
}

export async function changeClientPassword(cliCode, currentPassword, newPassword) {
  const res = await axios.patch(`${BASE_URL}/api/clients/${cliCode}/password`, {
    currentPassword, newPassword,
  });
  return res.data;
}

/** from/to: 'yyyy-MM-dd' (접수일 기준, 양끝 포함). 생략하면 전체 */
export async function fetchClientOrders(cliCode, { from, to } = {}) {
  const params = {};
  if (from) params.from = from;
  if (to) params.to = to;
  const res = await axios.get(`${BASE_URL}/api/clients/${cliCode}/orders`, { params });
  return res.data.map((o) => ({
    orderNum: o.orderNum,
    orderId: o.orderId,
    orderDate: o.orderDate ? new Date(o.orderDate) : null,
    status: o.status,
    items: (o.items || []).map((it) => ({
      itemNum: it.itemNum,
      product: it.product,
      productLabel: it.productLabel,
      width: it.width,
      length: it.length,
      rolls: it.rolls,
      destination: it.destination,
      note: it.note,
      cutDone: it.cutDone === "Y",   // 재단 작업 완료 → 고객 화면에는 '납품완료'로 표시
    })),
  }));
}

/** 자주 주문한 품목 (최근 90일, 같은 제품+규격 반복 횟수순) */
export async function fetchFrequentItems(cliCode) {
  if (!cliCode) return [];
  const res = await axios.get(`${BASE_URL}/api/clients/${cliCode}/frequent-items`);
  return res.data; // [{ product, productLabel, width, length, rolls, destination, note, orderCount }]
}

/** 지금 이 거래처에게 보여줄 팝업 1건. 없으면 null (204) */
export async function fetchActivePopup(cliCode) {
  const res = await axios.get(`${BASE_URL}/api/clients/${cliCode}/popup`);
  return res.status === 200 && res.data ? res.data : null; // { popupNum, title, content, contentVer }
}

export async function fetchClientDestinations(cliCode) {
  if (!cliCode) return [];
  const res = await axios.get(`${BASE_URL}/api/clients/${cliCode}/destinations`);
  return res.data;
}

export async function fetchClientFabrics(cliCode) {
  const res = await axios.get(`${BASE_URL}/api/clients/${cliCode}/fabrics`);
  // 같은 prodCode에 별칭이 여러 개일 수 있으므로 aliasNum 기반 유니크 키 사용
  return res.data.map((f) => ({
    value: String(f.aliasNum),   // select의 유니크 키
    aliasNum: f.aliasNum,
    aliasName: f.aliasName,
    prodCode: f.prodCode,
    prodName: f.prodName,
    label: f.aliasName,
    price: f.clientFabPrice,
  }));
}

export async function submitOrder({ cliCode, clientName, managerPhone, items, force = false }) {
  const payload = {
    cliCode,
    force,   // true 면 '같은 내용의 주문이 방금 접수됨' 확인을 건너뛰고 접수
    clientName: clientName || "",
    managerPhone: managerPhone || "",
    items: items.map((it) => ({
      // it.product는 이제 aliasNum(문자열). 백엔드엔 실제 prodCode를 보냄
      product: it.prodCode || "",
      // productLabel = 별칭(고객사가 부르는 이름). 백엔드가 가격 스냅샷 시 이걸로 별칭 매칭
      productLabel: it.aliasName || it.prodName || "",
      width: parseInt(it.width, 10) || 0,
      length: parseInt(it.length, 10) || 0,
      rolls: parseInt(it.rolls, 10) || 1,
      destination: it.destination?.trim() || clientName || "",
      note: it.note?.trim() || "",
    })),
  };

  const res = await axios.post(`${BASE_URL}/api/orders`, payload);
  return res.data;
}

/** 주문 접수 가능 여부 (주말/공휴일/심야 블록) */
export async function fetchOrderAvailability() {
  const res = await axios.get(`${BASE_URL}/api/orders/availability`);
  return res.data; // { available: boolean, reason: string|null, message: string|null }
}
