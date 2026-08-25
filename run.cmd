@echo off
call mvn spring-boot:run -Dspring-boot.run.profiles=dev
exit /b %ERRORLEVEL%
