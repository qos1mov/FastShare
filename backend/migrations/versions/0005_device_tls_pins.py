"""Device TLS certificate pins for the direct LAN preload path.

Revision ID: 0005
Revises: 0004
Create Date: 2026-12-09
"""

from __future__ import annotations

import sqlalchemy as sa
from alembic import op

revision = "0005"
down_revision = "0004"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("devices", sa.Column("tls_pin", sa.String(64), nullable=True))


def downgrade() -> None:
    op.drop_column("devices", "tls_pin")
