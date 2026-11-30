from dataclasses import asdict, dataclass
from datetime import datetime
from enum import Enum
from typing import Dict, List, Optional
import json


class NotificationStatus(Enum):
    READY = "READY"
    SENT = "SENT"
    FAILED = "FAILED"


@dataclass
class NotificationLog:
    log_id: int
    token: str
    title: str
    body: str
    alert_type: str
    route_id: str
    target_screen: str
    status: NotificationStatus
    created_at: str
    sent_at: Optional[str] = None
    error_message: Optional[str] = None

    def to_dict(self) -> Dict[str, Optional[str]]:
        data = asdict(self)
        data["status"] = self.status.value
        return data


class NotificationLogManager:
    def __init__(self):
        self.logs: List[NotificationLog] = []
        self.next_log_id = 1

    def create_log(
        self,
        token: str,
        title: str,
        body: str,
        alert_type: str,
        route_id: str,
        target_screen: str,
    ) -> NotificationLog:
        log = NotificationLog(
            log_id=self.next_log_id,
            token=token,
            title=title,
            body=body,
            alert_type=alert_type,
            route_id=route_id,
            target_screen=target_screen,
            status=NotificationStatus.READY,
            created_at=datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
        )
        self.logs.append(log)
        self.next_log_id += 1
        return log

    def mark_as_sent(self, log_id: int) -> bool:
        log = self.find_log(log_id)
        if log is None:
            return False

        log.status = NotificationStatus.SENT
        log.sent_at = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
        log.error_message = None
        return True

    def mark_as_failed(self, log_id: int, error_message: str) -> bool:
        log = self.find_log(log_id)
        if log is None:
            return False

        log.status = NotificationStatus.FAILED
        log.error_message = error_message
        return True

    def find_log(self, log_id: int) -> Optional[NotificationLog]:
        for log in self.logs:
            if log.log_id == log_id:
                return log
        return None

    def get_logs_by_status(self, status: NotificationStatus) -> List[NotificationLog]:
        return [log for log in self.logs if log.status == status]

    def get_logs_by_route(self, route_id: str) -> List[NotificationLog]:
        return [log for log in self.logs if log.route_id == route_id]

    def export_logs_as_json(self) -> str:
        return json.dumps(
            [log.to_dict() for log in self.logs],
            ensure_ascii=False,
            indent=2,
        )


def simulate_fcm_send(log_manager: NotificationLogManager, log: NotificationLog) -> None:
    try:
        if not log.token:
            raise ValueError("FCM token is empty")
        log_manager.mark_as_sent(log.log_id)
    except Exception as error:
        log_manager.mark_as_failed(log.log_id, str(error))


if __name__ == "__main__":
    manager = NotificationLogManager()

    congestion_log = manager.create_log(
        token="sample_fcm_token_8800",
        title="8800번 만석 위험 알림",
        body="강남역행 8800번 버스의 만석 위험이 높습니다. 3007번 대체 경로를 확인해보세요.",
        alert_type="CONGESTION_ALERT",
        route_id="8800",
        target_screen="ALTERNATIVE_ROUTE",
    )

    departure_log = manager.create_log(
        token="sample_fcm_token_departure",
        title="출발 시각 알림",
        body="07:41 출발 예정입니다. 정류장까지 이동 시간을 확인하세요.",
        alert_type="DEPARTURE_ALERT",
        route_id="8800",
        target_screen="ROUTE_DETAIL",
    )

    simulate_fcm_send(manager, congestion_log)
    simulate_fcm_send(manager, departure_log)

    print(manager.export_logs_as_json())
