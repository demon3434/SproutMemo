"""add_attachment_roles_and_answer_text

Revision ID: 202608010001
Revises: 202607310002
Create Date: 2026-08-01 10:00:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


# revision identifiers, used by Alembic.
revision: str = '202608010001'
down_revision: Union[str, Sequence[str], None] = '202607310002'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


SEED_ROLES = [
    {
        "id": 1,
        "code": "QUESTION",
        "name": "题目",
        "short_label": "题",
        "color_token": "ink",
        "is_default": True,
        "is_spoiler": False,
        "sort_order": 10,
        "is_active": True,
    },
    {
        "id": 2,
        "code": "ANSWER",
        "name": "答案解析",
        "short_label": "答",
        "color_token": "success",
        "is_default": False,
        "is_spoiler": True,
        "sort_order": 20,
        "is_active": True,
    },
]


def upgrade() -> None:
    op.create_table(
        'attachment_roles',
        sa.Column('id', sa.SmallInteger(), autoincrement=False, nullable=False),
        sa.Column('code', sa.String(length=20), nullable=False),
        sa.Column('name', sa.String(length=30), nullable=False),
        sa.Column('short_label', sa.String(length=10), nullable=False),
        sa.Column('color_token', sa.String(length=30), nullable=False),
        sa.Column('is_default', sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column('is_spoiler', sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column('sort_order', sa.Integer(), nullable=False, server_default='0'),
        sa.Column('is_active', sa.Boolean(), nullable=False, server_default=sa.true()),
        sa.PrimaryKeyConstraint('id'),
        sa.UniqueConstraint('code', name='uq_attachment_roles_code'),
    )
    op.create_index(op.f('ix_attachment_roles_code'), 'attachment_roles', ['code'], unique=True)
    op.create_index(op.f('ix_attachment_roles_is_active'), 'attachment_roles', ['is_active'], unique=False)

    conn = op.get_bind()
    for role in SEED_ROLES:
        existing = conn.execute(
            sa.text("SELECT id FROM attachment_roles WHERE id = :id OR code = :code"),
            {"id": role["id"], "code": role["code"]},
        ).fetchone()
        if not existing:
            conn.execute(
                sa.text(
                    """
                    INSERT INTO attachment_roles
                    (id, code, name, short_label, color_token, is_default, is_spoiler, sort_order, is_active)
                    VALUES
                    (:id, :code, :name, :short_label, :color_token, :is_default, :is_spoiler, :sort_order, :is_active)
                    """
                ),
                role,
            )

    op.add_column('notes', sa.Column('answer_text', sa.Text(), nullable=True))

    op.add_column('attachments', sa.Column('role_id', sa.SmallInteger(), nullable=True))
    conn.execute(
        sa.text(
            """
            UPDATE attachments
            SET role_id = (
                SELECT id FROM attachment_roles
                WHERE is_active = TRUE AND is_default = TRUE
                ORDER BY sort_order ASC, id ASC
                LIMIT 1
            )
            WHERE role_id IS NULL
            """
        )
    )
    with op.batch_alter_table('attachments') as batch_op:
        batch_op.alter_column('role_id', existing_type=sa.SmallInteger(), nullable=False)
        batch_op.create_foreign_key(
            'fk_attachments_role_id',
            'attachment_roles',
            ['role_id'],
            ['id'],
            ondelete='RESTRICT',
        )
    op.create_index(op.f('ix_attachments_role_id'), 'attachments', ['role_id'], unique=False)


def downgrade() -> None:
    op.drop_index(op.f('ix_attachments_role_id'), table_name='attachments')
    with op.batch_alter_table('attachments') as batch_op:
        batch_op.drop_constraint('fk_attachments_role_id', type_='foreignkey')
        batch_op.drop_column('role_id')
    op.drop_column('notes', 'answer_text')
    op.drop_index(op.f('ix_attachment_roles_is_active'), table_name='attachment_roles')
    op.drop_index(op.f('ix_attachment_roles_code'), table_name='attachment_roles')
    op.drop_table('attachment_roles')

