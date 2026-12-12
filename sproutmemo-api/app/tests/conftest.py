import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker
from sqlalchemy.pool import StaticPool

from app.core.config import settings
from app.db.session import Base, get_db
from app.main import app
from app.models.note import AttachmentRole
from app.services.stt_model_store import seed_default_stt_data

# Prevent unit tests from spawning real internet downloads on app startup
settings.STT_AUTO_DOWNLOAD_MODELS = False

# Create in-memory SQLite database for unit testing
SQLALCHEMY_DATABASE_URL = "sqlite:///:memory:"

engine = create_engine(
    SQLALCHEMY_DATABASE_URL,
    connect_args={"check_same_thread": False},
    poolclass=StaticPool,
)
TestingSessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)


@pytest.fixture(scope="session", autouse=True)
def create_test_db():
    # Create all tables on startup
    Base.metadata.create_all(bind=engine)
    seed_session = TestingSessionLocal()
    try:
        defaults = [
            AttachmentRole(
                id=1, code="QUESTION", name="题目", short_label="题",
                color_token="ink", is_default=True, is_spoiler=False, sort_order=10, is_active=True
            ),
            AttachmentRole(
                id=2, code="ANSWER", name="答案解析", short_label="答",
                color_token="success", is_default=False, is_spoiler=True, sort_order=20, is_active=True
            ),
        ]
        for r in defaults:
            if not seed_session.query(AttachmentRole).filter(AttachmentRole.id == r.id).first():
                seed_session.add(r)
        seed_session.commit()
        seed_default_stt_data(seed_session)
    finally:
        seed_session.close()
    yield
    # Drop all tables after testing finished
    Base.metadata.drop_all(bind=engine)


@pytest.fixture(name="db")
def db_fixture():
    """Yields a clean database session and rolls back changes after the test"""
    connection = engine.connect()
    transaction = connection.begin()
    session = TestingSessionLocal(bind=connection)
    
    yield session
    
    session.close()
    transaction.rollback()
    connection.close()


@pytest.fixture(name="client")
def client_fixture(db):
    """Override get_db dependency to use the test database session and yield TestClient"""
    def override_get_db():
        try:
            yield db
        finally:
            pass
            
    app.dependency_overrides[get_db] = override_get_db
    with TestClient(app) as test_client:
        yield test_client
    app.dependency_overrides.clear()
