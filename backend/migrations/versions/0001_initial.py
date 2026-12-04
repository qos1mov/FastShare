"""Initial schema: devices, tokens, pairing, transfers, download grants.

Revision ID: 0001
Revises:
Create Date: 2026-12-04
"""

from __future__ import annotations

import sqlalchemy as sa
from alembic import op

revision = "0001"
down_revision = None
branch_labels = None
depends_on = None

TZ = sa.DateTime(timezone=True)


def upgrade() -> None:
    op.create_table(
        "devices",
        sa.Column("device_id", sa.String(64), primary_key=True),
        sa.Column("name", sa.String(64), nullable=False),
        sa.Column("platform", sa.String(32), nullable=False),
        sa.Column("app_version", sa.String(32), nullable=False),
        sa.Column("created_at", TZ, nullable=False),
        sa.Column("revoked", sa.Boolean, nullable=False, server_default=sa.false()),
    )
    op.create_table(
        "device_tokens",
        sa.Column("token_hash", sa.String(64), primary_key=True),
        sa.Column(
            "device_id", sa.String(64), sa.ForeignKey("devices.device_id", ondelete="CASCADE"), nullable=False
        ),
        sa.Column("expires_at", TZ, nullable=False),
        sa.Column("revoked", sa.Boolean, nullable=False, server_default=sa.false()),
    )
    op.create_index("ix_device_tokens_device_id", "device_tokens", ["device_id"])
    op.create_table(
        "pairing_codes",
        sa.Column("code", sa.String(16), primary_key=True),
        sa.Column("device_id", sa.String(64), nullable=False),
        sa.Column("expires_at", TZ, nullable=False),
        sa.Column("used", sa.Boolean, nullable=False, server_default=sa.false()),
    )
    op.create_table(
        "pairings",
        sa.Column("device_a", sa.String(64), primary_key=True),
        sa.Column("device_b", sa.String(64), primary_key=True),
        sa.Column("created_at", TZ, nullable=False),
        sa.CheckConstraint("device_a < device_b", name="pairings_ordered"),
    )
    op.create_table(
        "transfers",
        sa.Column("transfer_id", sa.String(64), primary_key=True),
        sa.Column("source_device_id", sa.String(64), nullable=False),
        sa.Column("target_device_id", sa.String(64), nullable=False),
        sa.Column("display_name", sa.String(255), nullable=False),
        sa.Column("mime_type", sa.String(64), nullable=False),
        sa.Column("declared_size", sa.BigInteger, nullable=False),
        sa.Column("declared_sha256", sa.String(64), nullable=False),
        sa.Column("state", sa.String(16), nullable=False),
        sa.Column("created_at", TZ, nullable=False),
        sa.Column("expires_at", TZ, nullable=False),
        sa.Column("idempotency_key", sa.String(128), nullable=True),
        sa.Column("blob_key", sa.String(64), nullable=True),
        sa.Column("received_size", sa.BigInteger, nullable=False, server_default="0"),
        sa.Column("updated_at", TZ, nullable=True),
        sa.UniqueConstraint("source_device_id", "idempotency_key", name="transfers_idempotency"),
    )
    op.create_index("ix_transfers_source_device_id", "transfers", ["source_device_id"])
    op.create_index("ix_transfers_target_device_id", "transfers", ["target_device_id"])
    op.create_index("ix_transfers_expires_at", "transfers", ["expires_at"])
    op.create_table(
        "download_grants",
        sa.Column("grant_hash", sa.String(64), primary_key=True),
        sa.Column(
            "transfer_id",
            sa.String(64),
            sa.ForeignKey("transfers.transfer_id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.Column("device_id", sa.String(64), nullable=False),
        sa.Column("expires_at", TZ, nullable=False),
        sa.Column("used", sa.Boolean, nullable=False, server_default=sa.false()),
    )


def downgrade() -> None:
    op.drop_table("download_grants")
    op.drop_index("ix_transfers_expires_at", table_name="transfers")
    op.drop_index("ix_transfers_target_device_id", table_name="transfers")
    op.drop_index("ix_transfers_source_device_id", table_name="transfers")
    op.drop_table("transfers")
    op.drop_table("pairings")
    op.drop_table("pairing_codes")
    op.drop_index("ix_device_tokens_device_id", table_name="device_tokens")
    op.drop_table("device_tokens")
    op.drop_table("devices")
