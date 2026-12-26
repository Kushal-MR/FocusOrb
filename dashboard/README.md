# dashboard

Open the running FocusOrb backend at its root URL, such as <http://localhost:8080/> for local development, and enter a registered device token. See the [backend README](../backend/README.md) for setup and device registration.

The dashboard shows the 14 dates ending on the latest date with synced sleep. Each bar runs from bedtime to wake time and uses the offsets recorded on the phone. Blank dates have no qualifying night. Hover over or tab to a bar for time asleep and overnight heart rate, or expand **Sleep data table** for the same information as text. The average time asleep uses recorded nights.

The browser keeps the token in this tab's session storage unless you choose to remember it in local storage. It sends the token in the `Authorization` header. **Forget token** also clears other open dashboard tabs for this origin. A rejected token returns you to the prompt.

The source files are `index.html`, `style.css` and `app.js`. The backend's `processResources` task packages them as static files, so they need no separate server or frontend build.
