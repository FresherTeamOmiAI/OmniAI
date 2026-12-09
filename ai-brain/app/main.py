import hmac
import logging
import os
from contextlib import asynccontextmanager

from fastapi import Depends, FastAPI, Header, HTTPException, Request
from fastapi.responses import JSONResponse

from app.agent.graph import respond
from app.catalog_access import require_config
from app.llm.base import LLMError
from app.llm.factory import get_provider
from app.rag.search import prewarm
from app.rules.rewrite import rewrite as rewrite_answer
from app.schemas import ChatRequest, ChatResponse, RewriteRequest, RewriteResponse
from app.tools.internal_api import CUSTOMER_CONTEXT

log = logging.getLogger(__name__)
# uvicorn chỉ cấu hình logger của nó. Logger "app" in INFO (thời gian từng chặng của /chat, T-43.4) ra stderr.
# Không bật INFO cho root: httpx log mọi URL gọi ra ở mức INFO.
_app_log = logging.getLogger("app")
if not _app_log.handlers:
    _handler = logging.StreamHandler()
    _handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(name)s: %(message)s"))
    _app_log.addHandler(_handler)
    _app_log.setLevel(logging.INFO)
    # BRAIN_LOG_FILE: ghi thêm ra file (run-brain.bat đặt logs/brain.log) để bộ test trình duyệt đối chiếu token với log
    # backend (T-58.4, TC-42-01). Không đặt thì chỉ in ra stderr như trước.
    if os.environ.get("BRAIN_LOG_FILE"):
        _file = logging.FileHandler(os.environ["BRAIN_LOG_FILE"], encoding="utf-8")
        _file.setFormatter(_handler.formatter)
        _app_log.addHandler(_file)

@asynccontextmanager
async def lifespan(_app: FastAPI):
    # Nạp catalog ngầm ngay khi khởi động để câu chat đầu không chờ database (T-43.5). TestClient không chạy lifespan
    # trừ khi dùng `with TestClient(app)`, nên pytest không đụng database.
    prewarm()
    yield


app = FastAPI(title="OmniAI Brain", version="0.1.0", lifespan=lifespan)
# Thiếu CHATBOT_DB_URL hoặc LLM_API_KEY thì dừng ngay lúc khởi động, không chạy ở chế độ giả (decisions #25).
require_config()
provider = get_provider()


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "ok", "provider": provider.name}


@app.exception_handler(LLMError)
async def llm_unavailable(request: Request, error: LLMError) -> JSONResponse:
    log.warning("LLM không trả lời được: %s", error)
    return JSONResponse(status_code=502, content={"error": "llm_unavailable"})


def require_hub(x_internal_token: str | None = Header(default=None)) -> None:
    """Chỉ hub gọi được /chat (T-24.6, decisions #86): đã đặt INTERNAL_API_TOKEN thì header X-Internal-Token phải khớp.

    /chat nhận customer_id trong body, nên ai gọi thẳng được brain là đọc được đơn/hồ sơ của khách đó. Chưa đặt token
    (máy dev cũ) thì cho qua để không gãy, profile prod của backend bắt buộc đặt (T-24.8).
    """
    expected = os.getenv("INTERNAL_API_TOKEN", "").strip()
    if expected and not hmac.compare_digest(expected.encode(), (x_internal_token or "").encode()):
        raise HTTPException(status_code=401, detail="thiếu hoặc sai X-Internal-Token")


@app.post("/chat", response_model=ChatResponse, dependencies=[Depends(require_hub)])
def chat(request: ChatRequest) -> ChatResponse:
    token = CUSTOMER_CONTEXT.set(request.customer_context)
    try:
        return respond(request, provider)
    finally:
        CUSTOMER_CONTEXT.reset(token)


@app.post("/rewrite", response_model=RewriteResponse, dependencies=[Depends(require_hub)])
def rewrite(request: RewriteRequest) -> RewriteResponse:
    """Viết lại câu bị luật kênh chặn (US-28). Rỗng = không viết lại được, hub dùng câu fallback."""
    return rewrite_answer(request, provider)
