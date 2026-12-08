"""Durable Hand Mode preload metadata: claim state and sealed keys survive restarts.

Revision ID: 0004
Revises: 0003
Create Date: 2026-12-08
"""

from __future__ import annotations

import sqlalchemy as sa
from alembic import op

revision = "0004"
down_revision = "0003"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "preloads",
        sa.Column("preload_id", sa.String(64), primary_key=True),
        sa.Column("source_device_id", sa.String(64), nullable=False),
        sa.Column("mime_type", sa.String(64), nullable=False),
        sa.Column("preview_size", sa.BigInteger, nullable=False),
        sa.Column("full_size", sa.BigInteger, nullable=False),
        sa.Column("state", sa.String(16), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("expires_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("wrapped_keys", sa.JSON, nullable=False),
        sa.Column("claimed_by", sa.String(64), nullable=True),
        sa.Column("recipients", sa.JSON, nullable=False),
    )
    op.create_index("ix_preloads_source_device_id", "preloads", ["source_device_id"])
    op.create_index("ix_preloads_expires_at", "preloads", ["expires_at"])


def downgrade() -> None:
    op.drop_index("ix_preloads_expires_at", table_name="preloads")
    op.drop_index("ix_preloads_source_device_id", table_name="preloads")
    op.drop_table("preloads")
