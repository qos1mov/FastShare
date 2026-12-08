"""Device public keys for wrapping Hand Mode preload content keys.

Revision ID: 0003
Revises: 0002
Create Date: 2026-12-08
"""

from __future__ import annotations

import sqlalchemy as sa
from alembic import op

revision = "0003"
down_revision = "0002"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("devices", sa.Column("public_key", sa.String(1024), nullable=True))


def downgrade() -> None:
    op.drop_column("devices", "public_key")
