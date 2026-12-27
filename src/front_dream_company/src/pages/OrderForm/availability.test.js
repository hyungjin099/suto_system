// 실행: node --test src/pages/OrderForm/availability.test.js
import test from "node:test";
import assert from "node:assert/strict";
import { isUnavailable, syncItemsWithFabrics } from "./availability.js";

const opt = (value, aliasName, prodCode = "P") => ({ value, aliasName, prodCode, prodName: "공식명" });

test("고른 제품이 새 목록에 없으면 주문 불가", () => {
  assert.equal(isUnavailable({ product: "2" }, [opt("1", "A")]), true);
  assert.equal(isUnavailable({ product: "1" }, [opt("1", "A")]), false);
});

test("아직 제품을 고르지 않은 카드는 주문 불가가 아니다", () => {
  assert.equal(isUnavailable({ product: "" }, []), false);
});

test("별칭 이름이 바뀌었으면 담아 둔 이름도 새 이름으로 맞춘다 (옛 이름으로 보내면 서버가 거절)", () => {
  const items = [{ id: "x", product: "1", aliasName: "옛 이름", note: "메모" }];
  assert.deepEqual(syncItemsWithFabrics(items, [opt("1", "새 이름")]),
    [{ id: "x", product: "1", aliasName: "새 이름", prodCode: "P", prodName: "공식명", note: "메모" }]);
});

test("목록에서 빠진 제품은 담아 둔 이름과 입력 내용을 그대로 둔다", () => {
  const items = [{ id: "x", product: "9", aliasName: "80PP유광", note: "메모" }];
  assert.deepEqual(syncItemsWithFabrics(items, [opt("1", "A")]), items);
});
