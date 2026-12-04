"""Server-side transfer state machine.

Clients never set a state directly. Every change goes through `transition`,
which raises `IllegalTransition` for any move outside `LEGAL_TRANSITIONS`.
"""

from __future__ import annotations

from enum import StrEnum


class TransferState(StrEnum):
    CREATED = "created"
    UPLOADING = "uploading"
    READY = "ready"
    OFFERED = "offered"
    ACCEPTED = "accepted"
    DOWNLOADING = "downloading"
    COMPLETED = "completed"
    REJECTED = "rejected"
    CANCELLED = "cancelled"
    EXPIRED = "expired"
    FAILED = "failed"

    @property
    def is_terminal(self) -> bool:
        return self in TERMINAL_STATES


TERMINAL_STATES: frozenset[TransferState] = frozenset(
    {
        TransferState.COMPLETED,
        TransferState.REJECTED,
        TransferState.CANCELLED,
        TransferState.EXPIRED,
        TransferState.FAILED,
    }
)

_ENDINGS = {TransferState.CANCELLED, TransferState.EXPIRED, TransferState.FAILED}

LEGAL_TRANSITIONS: dict[TransferState, frozenset[TransferState]] = {
    TransferState.CREATED: frozenset({TransferState.UPLOADING, *_ENDINGS}),
    TransferState.UPLOADING: frozenset({TransferState.READY, *_ENDINGS}),
    TransferState.READY: frozenset({TransferState.OFFERED, *_ENDINGS}),
    TransferState.OFFERED: frozenset({TransferState.ACCEPTED, TransferState.REJECTED, *_ENDINGS}),
    TransferState.ACCEPTED: frozenset({TransferState.DOWNLOADING, *_ENDINGS}),
    TransferState.DOWNLOADING: frozenset({TransferState.COMPLETED, TransferState.FAILED, TransferState.EXPIRED}),
    TransferState.COMPLETED: frozenset(),
    TransferState.REJECTED: frozenset(),
    TransferState.CANCELLED: frozenset(),
    TransferState.EXPIRED: frozenset(),
    TransferState.FAILED: frozenset(),
}


class IllegalTransition(Exception):
    def __init__(self, current: TransferState, target: TransferState) -> None:
        super().__init__(f"illegal transfer transition {current.value} -> {target.value}")
        self.current = current
        self.target = target


def can_transition(current: TransferState, target: TransferState) -> bool:
    return target in LEGAL_TRANSITIONS[current]


def transition(current: TransferState, target: TransferState) -> TransferState:
    if not can_transition(current, target):
        raise IllegalTransition(current, target)
    return target
