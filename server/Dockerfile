FROM python:3.12-slim
RUN pip install --no-cache-dir cryptography==43.0.3 \
 && useradd --system --uid 10001 tvos \
 && mkdir /data && chown tvos /data
WORKDIR /app
COPY app.py pay.py ./
COPY static ./static
ENV PORT=8080 TVOS_DB=/data/tvos.db
VOLUME /data
EXPOSE 8080
USER tvos
CMD ["python3", "app.py"]
