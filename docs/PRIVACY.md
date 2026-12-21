# Workforce Guardian — Privacy & Employee Transparency

1. **No Covert Surveillance:** Location tracking operates strictly during an authorized active work shift explicitly started by the employee.
2. **Explicit Consent:** Registration requires checking and submitting explicit consent (`consent_accepted: true`), stored with timestamp and version.
3. **Visible Persistent Notification:** While tracking is active, Android requires and Workforce Guardian displays an ongoing foreground-service notification.
4. **Data Minimization:** The app does **not** request or collect camera, microphone, contacts, SMS, call logs, or unrelated personal files.
5. **30-Day Automatic Retention:** Raw location pings older than 30 days are automatically purged by the backend maintenance job (also runnable via `python -m app.cli purge --days 30` or `POST /api/v1/admin/retention/run`).
6. **Employee Visibility:** Employees can inspect their own recent location history, tracking status, reported accuracy, last successful sync, and device diagnostics at any time.
