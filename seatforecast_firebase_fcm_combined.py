from dataclasses import asdict, dataclass
from datetime import datetime
from enum import Enum
from typing import Dict, List, Optional
import json

try:
    import firebase_admin
    from firebase_admin import credentials, messaging
except ImportError:
    firebase_admin = None
    credentials = None
    messaging = None


class NotificationStatus(Enum):
    READY = "READY"
    SENT = "SENT"
    FAILED = "FAILED"


@dataclass
class FcmNotification:
    token: str
    title: str
    body: str
    alert_type: str
    route_id: str
    target_screen: str
    extra_data: Optional[Dict[str, str]] = None

    def to_data(self) -> Dict[str, str]:
        data = {
            "type": self.alert_type,
            "routeId": self.route_id,
            "targetScreen": self.target_screen,
        }
        if self.extra_data:
            data.update(self.extra_data)
        return data

    def to_payload(self) -> Dict:
        return {
            "message": {
                "token": self.token,
                "notification": {
                    "title": self.title,
                    "body": self.body,
                },
                "data": self.to_data(),
            }
        }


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

    def to_dict(self) -> Dict:
        data = asdict(self)
        data["status"] = self.status.value
        return data


class NotificationLogManager:
    def __init__(self):
        self.logs: List[NotificationLog] = []
        self.next_log_id = 1

    def create_log(self, notification: FcmNotification) -> NotificationLog:
        log = NotificationLog(
            log_id=self.next_log_id,
            token=notification.token,
            title=notification.title,
            body=notification.body,
            alert_type=notification.alert_type,
            route_id=notification.route_id,
            target_screen=notification.target_screen,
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


class SeatForecastFcmService:
    def __init__(self, service_account_path: Optional[str] = None):
        self.log_manager = NotificationLogManager()

        if service_account_path:
            self.initialize_firebase(service_account_path)

    def initialize_firebase(self, service_account_path: str) -> None:
        if firebase_admin is None:
            raise ImportError("firebase-admin package is not installed")

        if not firebase_admin._apps:
            cred = credentials.Certificate(service_account_path)
            firebase_admin.initialize_app(cred)

    def send_notification(self, notification: FcmNotification) -> Dict:
        log = self.log_manager.create_log(notification)

        try:
            if firebase_admin is None or messaging is None:
                self.log_manager.mark_as_sent(log.log_id)
                return {
                    "success": True,
                    "mode": "payload_only",
                    "message": "Firebase Admin SDK is not installed. Payload was created only.",
                    "payload": notification.to_payload(),
                    "log": log.to_dict(),
                }

            message = messaging.Message(
                token=notification.token,
                notification=messaging.Notification(
                    title=notification.title,
                    body=notification.body,
                ),
                data=notification.to_data(),
            )
            response = messaging.send(message)
            self.log_manager.mark_as_sent(log.log_id)

            return {
                "success": True,
                "mode": "firebase_send",
                "response": response,
                "log": log.to_dict(),
            }

        except Exception as error:
            self.log_manager.mark_as_failed(log.log_id, str(error))
            return {
                "success": False,
                "error": str(error),
                "log": log.to_dict(),
            }

    def create_congestion_notification(
        self,
        token: str,
        route_id: str,
        alternative_route: str,
    ) -> FcmNotification:
        return FcmNotification(
            token=token,
            title="좌석예보",
            body=f"{route_id}번 버스 만석 위험이 높아졌습니다. {alternative_route}번 대체 경로를 확인해보세요.",
            alert_type="CONGESTION_ALERT",
            route_id=route_id,
            target_screen="alternative_route",
            extra_data={"alternativeRoute": alternative_route},
        )

    def create_departure_notification(
        self,
        token: str,
        route_id: str,
        departure_time: str,
    ) -> FcmNotification:
        return FcmNotification(
            token=token,
            title="좌석예보",
            body=f"지금 출발하면 {departure_time} {route_id}번 버스를 탈 가능성이 높습니다.",
            alert_type="DEPARTURE_ALERT",
            route_id=route_id,
            target_screen="recommended_route",
            extra_data={"departureTime": departure_time},
        )

    def create_alternative_route_notification(
        self,
        token: str,
        current_route: str,
        alternative_route: str,
    ) -> FcmNotification:
        return FcmNotification(
            token=token,
            title="좌석예보",
            body=f"현재 {current_route}번 경로의 탑승 성공 확률이 낮습니다. {alternative_route}번 노선을 추천합니다.",
            alert_type="ALTERNATIVE_ROUTE_ALERT",
            route_id=current_route,
            target_screen="alternative_route",
            extra_data={
                "currentRoute": current_route,
                "alternativeRoute": alternative_route,
            },
        )

    def create_delay_notification(
        self,
        token: str,
        route_id: str,
        delay_minutes: int,
    ) -> FcmNotification:
        return FcmNotification(
            token=token,
            title="좌석예보",
            body=f"{route_id}번 노선에 약 {delay_minutes}분 지연이 발생했습니다. 우회 경로를 확인해보세요.",
            alert_type="DELAY_ALERT",
            route_id=route_id,
            target_screen="route_detail",
            extra_data={"delayMinutes": str(delay_minutes)},
        )


def run_sample() -> None:
    sample_token = "sample_fcm_token"
    service = SeatForecastFcmService()

    notifications = [
        service.create_congestion_notification(sample_token, "8800", "3007"),
        service.create_departure_notification(sample_token, "8800", "07:41"),
        service.create_alternative_route_notification(sample_token, "8800", "3007"),
        service.create_delay_notification(sample_token, "8800", 10),
    ]

    results = [service.send_notification(notification) for notification in notifications]

    print("=== SEND RESULTS ===")
    print(json.dumps(results, ensure_ascii=False, indent=2))
    print("\n=== NOTIFICATION LOGS ===")
    print(service.log_manager.export_logs_as_json())


if __name__ == "__main__":
    run_sample()
