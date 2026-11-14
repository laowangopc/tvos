# 简桌面服务端的运行环境镜像：只有 Python 和加密库，程序代码在运行时挂载进来。
# 依赖变了（改了这个文件）才需要重新构建；平时升级只换代码。
# 由 GitHub「部署服务器」工作流构建好后传到服务器加载——服务器不需要访问 Docker Hub。
FROM python:3.12-slim
RUN pip install --no-cache-dir cryptography==43.0.3
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
