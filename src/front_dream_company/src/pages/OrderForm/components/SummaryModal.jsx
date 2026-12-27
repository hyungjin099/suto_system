/* 주문 검토 모달 */

import { useEffect, useRef } from "react";
import { IconCheck } from "./Icons";
import { formatNumber } from "../utils";
import styles from "./SummaryModal.module.css";

const cx = (...args) => args.filter(Boolean).join(" ");

export default function SummaryModal({
  items,
  clientName,
  fabricOptions = [],
  totalRolls,
  submitting = false,
  submitError = "",
  duplicate = null,
  unavailable = null,   // 주문 불가로 거절된 제품명 목록
  onClose,
  onSubmit,
  onForceSubmit,
  onViewHistory,
}) {
  const pendingRef = useRef(false);

  useEffect(() => {
    const orig = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    return () => {
      document.body.style.overflow = orig;
    };
  }, []);

  useEffect(() => {
    if (submitError || duplicate || unavailable) pendingRef.current = false;
  }, [submitError, duplicate, unavailable]);

  const handleSubmit = () => {
    if (pendingRef.current || submitting) return;
    pendingRef.current = true;
    onSubmit();
  };

  // 같은 내용의 주문이 이미 접수되어 있는데도 새로 접수하겠다고 확인한 경우
  const handleForceSubmit = () => {
    if (pendingRef.current || submitting) return;
    pendingRef.current = true;
    onForceSubmit();
  };

  const dupTime = duplicate?.orderDate
    ? duplicate.orderDate.toLocaleTimeString("ko-KR", { hour: "2-digit", minute: "2-digit", hour12: false })
    : "";

  return (
    // 접수 중에는 바깥을 눌러도 닫히지 않게 한다(닫으면 결과를 못 보고 다시 제출하게 됨)
    <div onClick={submitting ? undefined : onClose} className={styles.overlay}>
      <div className={styles.modal} onClick={(e) => e.stopPropagation()}>
        <div className={styles.handle} />
        <h2 className={styles.heading}>주문 내용을 확인해 주세요</h2>

        {/* items table */}
        <div className={styles.itemsTable}>
          {items.map((it) => {
            const label =
              fabricOptions.find((f) => f.value === it.product)?.label ||
              it.aliasName ||
              it.prodName ||
              it.prodCode ||
              it.product;
            const dest = it.destination?.trim() || clientName;
            return (
              <div key={it.id} className={styles.itemRow}>
                <div className={styles.itemHeader}>
                  <span className={styles.itemName}>{label}</span>
                  <span className={styles.itemRolls}>{parseInt(it.rolls, 10)}롤</span>
                </div>
                <div className={styles.itemDims}>
                  {formatNumber(it.width)}
                  <span className={styles.unit}>mm</span>
                  <span className={styles.timesSep}>×</span>
                  {formatNumber(it.length)}
                  <span className={styles.unit}>m</span>
                </div>
                <div className={styles.itemDest}>
                  <span className={styles.destLabel}>납품처</span>
                  <span className={styles.destValue}>{dest}</span>
                </div>
              </div>
            );
          })}
          <div className={styles.totalRow}>
            <span>합계</span>
            <span className={styles.totalVal}>
              총 {items.length}건 · {totalRolls}롤
            </span>
          </div>
        </div>

        {submitError && (
          <p className={styles.errorMsg}>{submitError}</p>
        )}

        {submitting && (
          <p className={styles.pendingNote}>
            접수 처리 중입니다. 완료까지 몇 초 걸릴 수 있어요. 창을 닫거나 새로고침하지 말고 기다려 주세요.
          </p>
        )}

        {duplicate && (
          <div className={styles.dupBox} role="alert">
            <div className={styles.dupTitle}>같은 내용의 주문이 이미 접수되어 있습니다</div>
            <p className={styles.dupText}>
              {duplicate.orderId
                ? <>주문번호 <b>{duplicate.orderId}</b>{dupTime ? ` (${dupTime} 접수)` : ""}과(와) 내용이 같습니다.</>
                : duplicate.message}
              <br />
              중복 접수를 막기 위해 확인을 부탁드립니다. 먼저 접수된 주문이 맞는지 주문 내역에서 확인해 주세요.
            </p>
          </div>
        )}

        {unavailable && (
          <div className={styles.dupBox} role="alert">
            <div className={styles.dupTitle}>현재 주문할 수 없는 제품이 있어 접수되지 않았습니다</div>
            <ul className={styles.unavailableList}>
              {unavailable.map((name) => <li key={name}>{name}</li>)}
            </ul>
            <p className={styles.dupText}>해당 제품을 빼거나 다른 제품으로 바꾼 뒤 다시 접수해 주세요.</p>
          </div>
        )}

        {unavailable ? (
          <div className={styles.actions}>
            <button type="button" onClick={onClose} className={styles.submitBtn}>
              주문서 수정하기
            </button>
          </div>
        ) : duplicate ? (
          <div className={styles.actions}>
            <button type="button" onClick={onViewHistory} disabled={submitting} className={styles.cancelBtn}>
              주문 내역 확인
            </button>
            <button type="button" onClick={handleForceSubmit} disabled={submitting} className={styles.submitBtn}>
              {submitting ? "접수 중…" : "그래도 접수"}
            </button>
          </div>
        ) : (
          <div className={styles.actions}>
            <button
              type="button"
              onClick={onClose}
              disabled={submitting}
              className={styles.cancelBtn}
            >
              수정
            </button>
            <button
              type="button"
              onClick={handleSubmit}
              disabled={submitting}
              className={styles.submitBtn}
            >
              {submitting ? "접수 중…" : <><IconCheck /> 주문 제출</>}
            </button>
          </div>
        )}
      </div>
    </div>
  );
}
