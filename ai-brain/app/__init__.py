# T-58.17: chạy thẳng từ IDE / terminal vẫn nhận .env của repo (script .bat đã nạp hộ thì biến có sẵn, không ghi đè).
from app.dotenv import load as _load_dotenv

_load_dotenv()
