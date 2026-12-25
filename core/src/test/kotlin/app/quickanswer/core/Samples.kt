package app.quickanswer.core

object Samples {
    const val NOTES = """# FreshRoute
FreshRoute is a web and mobile platform for milk and vegetable delivery. It connects small farmers with homes in Bengaluru.

## Why
Farmers were losing 18% of their produce because orders came by phone calls and got mixed up.

## Technology
The backend is written in Python with FastAPI. It exposes a REST API to the React web app and the Flutter mobile app.
The database is PostgreSQL. We use Redis to cache the product list for 5 minutes.
Background jobs like SMS alerts run in Celery.

## Database
PostgreSQL was chosen because orders, payments and stock must change together in one transaction. If payment fails, the stock is restored.

## Login and security
Users log in with an OTP on mobile. The server gives a JWT token that expires in 30 minutes. Passwords are not stored.

## My work
I built the order module and the route planning module. The team had 4 people.

## Challenges
Two people could buy the last item at the same time. We solved it with row level locking in PostgreSQL.
Route planning was slow, it took 40 seconds for 200 orders. We grouped the orders by area first and it came down to 3 seconds.

## Deployment
It runs in Docker containers on AWS EC2 behind Nginx. GitHub Actions runs the tests and deploys.

## Results
Wastage came down from 18% to 7% in four months. 1200 homes are using it.

## Future
We want to add demand prediction for each area."""

    val BANK = Analyzer.STANDARD.map { Prepared(it.first(), it.drop(1), "Answer for ${it.first()}") } +
        Prepared("How does the Redis cache work here?", emptyList(), "Answer about Redis cache")
    val PACK = Pack("t", "FreshRoute", NOTES, "What it is: FreshRoute delivers milk.\nDatabase: PostgreSQL", BANK, studied = true)
}
