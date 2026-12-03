# Sonde de sessions : lit le journal du SMF Open5GS par le socket Docker et publie les événements.
FROM python:3.12-slim
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY probe.py .
EXPOSE 8095
CMD ["python", "-u", "probe.py"]
