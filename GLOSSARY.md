# PublicTransportViewer

Android app showing real-time public transport for Lodz: live vehicle positions on a map, stop departure boards with delays, and service alerts.

## Language

**Realtime feed**:
A GTFS Realtime protobuf feed published by the Lodz Open Data portal — one of Vehicle Positions, Trip Updates or Service Alerts. Each **Realtime feed** is polled on its own cadence and may fail independently.
_Avoid_: live stream, realtime source
