import { createBrowserRouter } from 'react-router'
import { RequireAuth, RequireManagement } from '@/features/auth/guards'
import { NotFoundPage, RouteErrorPage } from '@/pages/NotFoundPage'

// Signing in happens on Keycloak's own pages, so the app has none of its own; everything below loads on demand.
const page = {
  appLayout: async () => ({ Component: (await import('./AppLayout')).AppLayout }),
  home: async () => ({ Component: (await import('./HomeRedirect')).HomeRedirect }),
  dashboard: async () => ({ Component: (await import('@/features/dashboard/DashboardPage')).DashboardPage }),
  projects: async () => ({ Component: (await import('@/features/projects/ProjectsPage')).ProjectsPage }),
  projectLayout: async () => ({ Component: (await import('@/features/projects/ProjectLayout')).ProjectLayout }),
  board: async () => ({ Component: (await import('@/features/board/BoardPage')).BoardPage }),
  projectOverview: async () => ({ Component: (await import('@/features/projects/ProjectOverviewPage')).ProjectOverviewPage }),
  projectSettings: async () => ({ Component: (await import('@/features/projects/ProjectSettingsPage')).ProjectSettingsPage }),
  notifications: async () => ({ Component: (await import('@/features/notifications/NotificationsPage')).NotificationsPage }),
  profile: async () => ({ Component: (await import('@/features/profile/ProfilePage')).ProfilePage }),
  managementLayout: async () => ({ Component: (await import('./ManagementLayout')).ManagementLayout }),
  overview: async () => ({ Component: (await import('@/features/management/ManagementOverviewPage')).ManagementOverviewPage }),
  teamActivity: async () => ({ Component: (await import('@/features/management/TeamActivityPage')).TeamActivityPage }),
  workload: async () => ({ Component: (await import('@/features/management/WorkloadPage')).WorkloadPage }),
  activityLogs: async () => ({ Component: (await import('@/features/management/ActivityLogsPage')).ActivityLogsPage }),
  users: async () => ({ Component: (await import('@/features/management/UsersPage')).UsersPage }),
  user: async () => ({ Component: (await import('@/features/management/UserDetailPage')).UserDetailPage }),
  managementProjects: async () => ({ Component: (await import('@/features/management/ManagementProjectsPage')).ManagementProjectsPage }),
}

export const router = createBrowserRouter([
  {
    errorElement: <RouteErrorPage />,
    children: [
      {
        element: <RequireAuth />,
        children: [
          {
            lazy: page.appLayout,
            children: [
              { path: '/', lazy: page.home },
              { path: '/dashboard', lazy: page.dashboard },
              { path: '/projects', lazy: page.projects },
              {
                path: '/projects/:projectId',
                lazy: page.projectLayout,
                children: [
                  { index: true, lazy: page.board },
                  { path: 'overview', lazy: page.projectOverview },
                  { path: 'settings', lazy: page.projectSettings },
                ],
              },
              { path: '/notifications', lazy: page.notifications },
              { path: '/profile', lazy: page.profile },
              {
                path: '/management',
                element: <RequireManagement />,
                children: [
                  {
                    lazy: page.managementLayout,
                    children: [
                      { index: true, lazy: page.overview },
                      { path: 'team-activity', lazy: page.teamActivity },
                      { path: 'workload', lazy: page.workload },
                      { path: 'activity-logs', lazy: page.activityLogs },
                      { path: 'users', lazy: page.users },
                      { path: 'users/:userId', lazy: page.user },
                      { path: 'projects', lazy: page.managementProjects },
                    ],
                  },
                ],
              },
              { path: '*', element: <NotFoundPage /> },
            ],
          },
        ],
      },
    ],
  },
])
