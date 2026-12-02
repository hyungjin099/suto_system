/* 21:00~22:00 새 주문 불가 안내 (다음 날 시트를 준비하는 시간) */

import ConfirmDialog from "./ConfirmDialog";

/** 관리자 PC 시계 기준 21시대인지 (서버도 같은 규칙으로 한 번 더 막는다) */
export const isSwitchingHour = () => new Date().getHours() === 21;

export default function OrderTimeBlockedDialog({ onClose }) {
  return (
    <ConfirmDialog
      title="지금은 새 주문을 넣을 수 없어요"
      body={
        <div style={{ fontSize: 13, lineHeight: 1.6 }}>
          <b>21:00 ~ 22:00</b>은 다음 날 주문서(시트)를 준비하는 시간이라 새 주문을 받지 않아요.
          <br />
          <b>22:00 이후</b>에 다시 입력해 주세요. 입력한 주문은 다음 영업일 시트에 들어가요.
        </div>
      }
      confirmLabel="확인"
      hideCancel
      onCancel={onClose}
      onConfirm={onClose}
    />
  );
}
