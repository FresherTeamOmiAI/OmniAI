"""T-58.17: .env nạp giống _env.bat, biến có sẵn không bị ghi đè, tìm ở thư mục cha, tắt được."""

from app.dotenv import load, locate, read


def test_reads_like_env_bat(tmp_path):
    env = tmp_path / ".env"
    env.write_text("# chú thích\nLLM_API_KEY=abc\nLLM_MODEL=\n  CHATBOT_DB_URL=postgresql://x?sslmode=require\nlỗi\n"
                   "INTERNAL_API_TOKEN=tok  \n", encoding="utf-8")
    # Giá trị giữ nguyên kể cả khoảng trắng cuối, như _env.bat (app chạy bằng .bat nhận đúng chuỗi đó).
    assert read(env) == {"LLM_API_KEY": "abc", "CHATBOT_DB_URL": "postgresql://x?sslmode=require",
                         "INTERNAL_API_TOKEN": "tok  "}


def test_existing_variables_win_and_parent_folder_is_found(tmp_path):
    (tmp_path / ".env").write_text("LLM_API_KEY=from-file\nLLM_PROVIDER=groq\n", encoding="utf-8")
    brain = tmp_path / "ai-brain"
    brain.mkdir()
    environ = {"LLM_API_KEY": "from-real-env"}
    assert load(environ, start=brain) == 1
    assert environ == {"LLM_API_KEY": "from-real-env", "LLM_PROVIDER": "groq"}
    assert locate(brain) == tmp_path / ".env"


def test_can_be_turned_off(tmp_path):
    (tmp_path / ".env").write_text("A=1\n", encoding="utf-8")
    environ = {"OMNIAI_DOTENV": "false"}
    assert load(environ, start=tmp_path) == 0 and "A" not in environ
