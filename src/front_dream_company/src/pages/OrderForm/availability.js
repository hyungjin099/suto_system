/* 주문서에 담긴 품목이 지금도 주문할 수 있는 제품인지 판정
 * (화면을 열어 둔 사이 관리자가 제품을 미사용 처리하거나 별칭을 지우면 최신 목록에서 빠진다)
 */

/** 제품을 골랐는데 최신 목록에는 없는 품목 */
export const isUnavailable = (item, fabricOptions) =>
  !!item.product && !fabricOptions.some((f) => f.value === item.product);

/** 목록을 새로 불러온 뒤, 담아 둔 제품명·코드를 최신 값으로 맞춘다. 목록에서 빠진 품목은 그대로 둔다(이름 표시용). */
export const syncItemsWithFabrics = (items, fabricOptions) =>
  items.map((it) => {
    const fab = fabricOptions.find((f) => f.value === it.product);
    if (!fab) return it;
    return { ...it, aliasName: fab.aliasName || "", prodCode: fab.prodCode || "", prodName: fab.prodName || "" };
  });
